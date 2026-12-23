package io.littlehorse.sdk.common.config;

import io.grpc.CallCredentials;
import io.grpc.Channel;
import io.grpc.Grpc;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.TlsChannelCredentials;
import io.littlehorse.sdk.common.auth.OAuthClient;
import io.littlehorse.sdk.common.auth.OAuthConfig;
import io.littlehorse.sdk.common.auth.OAuthCredentialsProvider;
import io.littlehorse.sdk.common.exception.LHMisconfigurationException;
import java.io.File;
import java.io.IOException;
import java.net.URI;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Connection and authentication state shared by the stubs of one LHConfig. */
final class LHClientRuntime {
    // Preserve the logging category used by existing client configurations.
    private static final Logger log = LoggerFactory.getLogger(LHConfig.class);

    // Interceptors can wrap the transport in a Channel that no longer exposes shutdown.
    private record Connection(ManagedChannel transport, Channel channel) {}

    private final Map<String, Connection> channels = new HashMap<>();
    private OAuthClient oauthClient;
    private OAuthConfig oauthConfig;
    private OAuthCredentialsProvider oauthCredentialsProvider;

    Channel getChannel(LHConfig config, String host, int port) {
        String hostKey = host + ":" + port;
        var cached = channels.get(hostKey);
        if (cached != null) {
            return cached.channel();
        }

        ManagedChannelBuilder<?> builder;

        String caCertFile = config.getOrSetDefault(LHConfig.CA_CERT_KEY, null);
        String clientCertFile = config.getOrSetDefault(LHConfig.CLIENT_CERT_KEY, null);
        String clientKeyFile = config.getOrSetDefault(LHConfig.CLIENT_KEY_KEY, null);

        if (LHConfig.DEFAULT_PROTOCOL.equals(config.getApiProtocol())) {
            log.warn("Using insecure channel!");
            builder = ManagedChannelBuilder.forAddress(host, port).usePlaintext();
        } else {
            log.info("Using secure connection!");
            TlsChannelCredentials.Builder tlsBuilder = TlsChannelCredentials.newBuilder();

            if (caCertFile != null) {
                try {
                    tlsBuilder.trustManager(new File(caCertFile));
                } catch (IOException e) {
                    throw new LHMisconfigurationException("Error accessing to certificate", e);
                }
            }

            if (clientCertFile != null && clientKeyFile != null) {
                log.info("Using mtls!");
                try {
                    tlsBuilder.keyManager(new File(clientCertFile), new File(clientKeyFile));
                } catch (IOException e) {
                    throw new LHMisconfigurationException("Error accessing to certificate", e);
                }
            }

            builder = Grpc.newChannelBuilderForAddress(host, port, tlsBuilder.build());
        }
        builder = builder.keepAliveTime(config.getKeepaliveTimeMs(), TimeUnit.MILLISECONDS)
                .keepAliveTimeout(config.getKeepaliveTimeoutMs(), TimeUnit.MILLISECONDS)
                .keepAliveWithoutCalls(true);

        ManagedChannel transport = builder.build();
        try {
            Channel channel = config.applyInterceptors(transport);
            channels.put(hostKey, new Connection(transport, channel));
            return channel;
        } catch (RuntimeException | Error failure) {
            try {
                transport.shutdownNow();
            } catch (RuntimeException | Error cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            throw failure;
        }
    }

    CallCredentials oauthCredentials() {
        return oauthCredentialsProvider;
    }

    boolean isOauth(LHConfig config) {
        String clientId = config.getOrSetDefault(LHConfig.OAUTH_CLIENT_ID_KEY, null);
        String clientSecret = config.getOrSetDefault(LHConfig.OAUTH_CLIENT_SECRET_KEY, null);
        String tokenEndpointUrl = config.getOrSetDefault(LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, null);

        if (clientId == null && clientSecret == null && tokenEndpointUrl == null) {
            log.debug("OAuth is disable");
            return false;
        }

        if (clientId == null || clientSecret == null || tokenEndpointUrl == null) {
            throw new IllegalArgumentException("OAuth Configuration is Missing");
        }

        log.debug("OAuth is enable");

        if (oauthConfig == null) {
            String caCert = config.getOrSetDefault(LHConfig.OAUTH_CA_CERT_KEY, null);
            oauthConfig = OAuthConfig.builder()
                    .tokenEndpointURI(URI.create(tokenEndpointUrl))
                    .clientId(clientId)
                    .clientSecret(clientSecret)
                    .caCert(caCert == null ? null : new File(caCert))
                    .build();
        }

        if (oauthClient == null) {
            oauthClient = new OAuthClient(oauthConfig);
        }

        if (oauthCredentialsProvider == null) {
            oauthCredentialsProvider = new OAuthCredentialsProvider(oauthClient);
        }

        return true;
    }
}
