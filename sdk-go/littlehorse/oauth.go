package littlehorse

import (
	"context"
	"crypto/tls"
	"crypto/x509"
	"encoding/json"
	"fmt"
	"log"
	"net/http"
	"os"
	"path/filepath"
	"sync"

	"github.com/coreos/go-oidc/v3/oidc"
	"golang.org/x/oauth2"
	"golang.org/x/oauth2/clientcredentials"
	"google.golang.org/grpc/credentials"
	"google.golang.org/grpc/credentials/oauth"
)

type OauthFlow int64

const (
	AuthorizationCode OauthFlow = iota
	ClientCredentials
	Undefined
)

type OauthConfig struct {
	ClientId            string
	ClientSecret        string
	AuthServer          string
	TokenEndpointUrl    string
	CallbackPort        int32
	CredentialsLocation string
	CaCert              string
}

func (oauthConfig *OauthConfig) IsEnabled() bool {
	return oauthConfig.DeduceFlow() != Undefined
}

// Implicit configurations instead of explicitly set the desired flow
// ClientCredentials needs ClientId and ClientSecret
// AuthorizationCode only needs ClientId
// AuthServer is always mandatory
func (oauthConfig *OauthConfig) DeduceFlow() OauthFlow {
	if oauthConfig.ClientId != "" && oauthConfig.TokenEndpointUrl != "" && oauthConfig.ClientSecret != "" {
		return ClientCredentials
	}

	if oauthConfig.ClientId != "" && oauthConfig.AuthServer != "" {
		return AuthorizationCode
	}

	return Undefined
}

func (oauthConfig *OauthConfig) IsClientCredentials() bool {
	return oauthConfig.DeduceFlow() == ClientCredentials
}

func (oauthConfig *OauthConfig) IsAuthorizationCode() bool {
	return oauthConfig.DeduceFlow() == AuthorizationCode
}

// WithHTTPClient returns a context whose HTTP calls to the authorization server also trust CaCert.
func (oauthConfig *OauthConfig) WithHTTPClient(ctx context.Context) (context.Context, error) {
	client, err := oauthConfig.httpClient()
	if err != nil || client == nil {
		return ctx, err
	}
	return oidc.ClientContext(ctx, client), nil
}

// httpClient returns nil when no CaCert is set, so the default client is used.
func (oauthConfig *OauthConfig) httpClient() (*http.Client, error) {
	if oauthConfig.CaCert == "" {
		return nil, nil
	}

	ca, err := os.ReadFile(oauthConfig.CaCert)
	if err != nil {
		return nil, fmt.Errorf("can't read %s: %w", OAUTH_CA_CERT_KEY, err)
	}

	pool, err := x509.SystemCertPool()
	if err != nil {
		pool = x509.NewCertPool()
	}
	if !pool.AppendCertsFromPEM(ca) {
		return nil, fmt.Errorf("invalid %s: no PEM certificates found in %s", OAUTH_CA_CERT_KEY, oauthConfig.CaCert)
	}

	transport := http.DefaultTransport.(*http.Transport).Clone()
	transport.TLSClientConfig = &tls.Config{RootCAs: pool, MinVersion: tls.VersionTLS12}
	return &http.Client{Transport: transport}, nil
}

type FileTokenSource struct {
	CredentialsLocation string
	OauthConfig         oauth2.Config
	httpClient          *http.Client
	cache               *tokenCache
}

// tokenCache is shared by the copies of a FileTokenSource, so the file is read only when it changes.
type tokenCache struct {
	mu    sync.Mutex
	token *oauth2.Token
	file  os.FileInfo
}

// GetRequestMetadata gets the request metadata as a map from a TokenSource.
func (fileTokenSource FileTokenSource) GetRequestMetadata(ctx context.Context, uri ...string) (map[string]string, error) {
	token, err := fileTokenSource.token(ctx)
	if err != nil {
		log.Fatal(err)
	}
	return map[string]string{
		"authorization": token.Type() + " " + token.AccessToken,
	}, nil
}

func (fileTokenSource FileTokenSource) token(ctx context.Context) (*oauth2.Token, error) {
	cache := fileTokenSource.cache
	if cache == nil {
		cache = &tokenCache{}
	}
	cache.mu.Lock()
	defer cache.mu.Unlock()

	path := fileTokenSource.CredentialsLocation
	if _, err := cache.load(path); err != nil {
		return nil, err
	}
	if cache.token.Valid() {
		return cache.token, nil
	}

	if fileTokenSource.httpClient != nil {
		ctx = oidc.ClientContext(ctx, fileTokenSource.httpClient)
	}
	token, err := fileTokenSource.OauthConfig.TokenSource(ctx, cache.token).Token()
	if err != nil {
		return nil, err
	}
	// A login saved while the refresh was in flight is newer, so it wins over the refreshed token.
	changed, err := cache.load(path)
	if err != nil {
		return nil, err
	}
	if changed {
		return cache.token, nil
	}
	if err := SaveToken(path, token); err != nil {
		return nil, err
	}
	if cache.file, err = os.Stat(path); err != nil {
		return nil, err
	}
	cache.token = token
	return cache.token, nil
}

// load reads the file again if another process, such as 'lhctl login' in another terminal,
// replaced it since the last read, and reports whether it did.
func (cache *tokenCache) load(path string) (bool, error) {
	file, err := os.Stat(path)
	if err != nil {
		return false, fmt.Errorf("OAuth2 is enabled but it was not possible to load the credentials: %w. Run 'lhctl login'", err)
	}
	if cache.token != nil && os.SameFile(cache.file, file) && cache.file.ModTime().Equal(file.ModTime()) {
		return false, nil
	}
	token, err := readToken(path, file)
	if err != nil {
		return false, err
	}
	cache.token, cache.file = token, file
	return true, nil
}

func readToken(path string, file os.FileInfo) (*oauth2.Token, error) {
	// The file holds a refresh token, so it must stay readable only by the current user.
	if file.Mode().Perm()&0o077 != 0 {
		if err := os.Chmod(path, 0o600); err != nil {
			log.Printf("Warning: %s is readable by other users and its permissions can't be changed: %v", path, err)
		}
	}
	data, err := os.ReadFile(path)
	if err != nil {
		return nil, err
	}
	token := &oauth2.Token{}
	if err := json.Unmarshal(data, token); err != nil {
		return nil, fmt.Errorf("invalid credentials in %s: %w", path, err)
	}
	return token, nil
}

// SaveToken writes the token to path, readable only by the current user. It replaces the
// file in one step, so a reader never sees a partly written file.
func SaveToken(path string, token *oauth2.Token) error {
	data, err := json.MarshalIndent(token, "", "    ")
	if err != nil {
		return err
	}
	dir := filepath.Dir(path)
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return err
	}
	// CreateTemp creates the file with mode 0600.
	tmp, err := os.CreateTemp(dir, "."+filepath.Base(path)+"-*")
	if err != nil {
		return err
	}
	defer os.Remove(tmp.Name())

	if _, err := tmp.Write(data); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Sync(); err != nil {
		tmp.Close()
		return err
	}
	if err := tmp.Close(); err != nil {
		return err
	}
	return os.Rename(tmp.Name(), path)
}

// RequireTransportSecurity indicates whether the credentials requires transport security.
func (fileTokenSource FileTokenSource) RequireTransportSecurity() bool {
	return true
}

// Returns an object that implements:
//
//	type PerRPCCredentials interface {
//			GetRequestMetadata(ctx context.Context, uri ...string) (map[string]string, error)
//			RequireTransportSecurity() bool
//	}
func (oauthConfig *OauthConfig) GetTokenSource() credentials.PerRPCCredentials {
	client, err := oauthConfig.httpClient()
	if err != nil {
		log.Fatal(err)
	}
	ctx := context.TODO()
	if client != nil {
		ctx = oidc.ClientContext(ctx, client)
	}

	switch oauthConfig.DeduceFlow() {
	case AuthorizationCode:
		provider, err := oidc.NewProvider(ctx, oauthConfig.AuthServer)
		if err != nil {
			log.Fatal(err)
		}
		oauth2Config := oauth2.Config{
			ClientID: oauthConfig.ClientId,
			Endpoint: provider.Endpoint(),
			Scopes:   []string{oidc.ScopeOpenID},
		}
		return FileTokenSource{
			CredentialsLocation: oauthConfig.CredentialsLocation,
			OauthConfig:         oauth2Config,
			httpClient:          client,
			cache:               &tokenCache{},
		}
	default:
		config := &clientcredentials.Config{
			ClientID:     oauthConfig.ClientId,
			ClientSecret: oauthConfig.ClientSecret,
			TokenURL:     oauthConfig.TokenEndpointUrl,
		}
		return oauth.TokenSource{TokenSource: oauth2.ReuseTokenSource(nil, config.TokenSource(ctx))}
	}
}
