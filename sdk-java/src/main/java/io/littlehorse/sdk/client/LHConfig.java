package io.littlehorse.sdk.client;

import io.grpc.ClientInterceptor;
import io.littlehorse.sdk.common.adapter.LHTypeAdapter;
import io.littlehorse.sdk.common.adapter.LHTypeAdapterRegistry;
import io.littlehorse.sdk.common.auth.OAuthConfig;
import io.littlehorse.sdk.common.config.ConfigSource;
import io.littlehorse.sdk.common.proto.TenantId;
import java.io.File;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Properties;
import lombok.AccessLevel;
import lombok.Getter;

/**
 * Immutable client and worker settings. Building a config resolves defaults and validates
 * settings without opening channels, reading certificates, or fetching OAuth tokens.
 *
 * <p>Each build snapshots the settings and registrations. Registered adapters and interceptors
 * remain caller-owned and must be safe to share between consumers of this config.
 *
 * <p>Applications using {@link io.littlehorse.sdk.common.config.LHConfig} can continue to
 * use that class for its stub and worker APIs.
 */
@Getter
public final class LHConfig {
    public static final String API_HOST_KEY = "LHC_API_HOST";
    public static final String API_PORT_KEY = "LHC_API_PORT";
    public static final String API_PROTOCOL_KEY = "LHC_API_PROTOCOL";
    public static final String TENANT_ID_KEY = "LHC_TENANT_ID";
    public static final String GRPC_KEEPALIVE_TIME_MS_KEY = "LHC_GRPC_KEEPALIVE_TIME_MS";
    public static final String GRPC_KEEPALIVE_TIMEOUT_MS_KEY = "LHC_GRPC_KEEPALIVE_TIMEOUT_MS";
    public static final String GRPC_RESOURCE_EXHAUSTED_RETRY_KEY = "LHC_GRPC_RESOURCE_EXHAUSTED_RETRY";
    public static final String CA_CERT_KEY = "LHC_CA_CERT";
    public static final String CLIENT_CERT_KEY = "LHC_CLIENT_CERT";
    public static final String CLIENT_KEY_KEY = "LHC_CLIENT_KEY";
    public static final String OAUTH_CLIENT_ID_KEY = "LHC_OAUTH_CLIENT_ID";
    public static final String OAUTH_CLIENT_SECRET_KEY = "LHC_OAUTH_CLIENT_SECRET";
    public static final String OAUTH_ACCESS_TOKEN_URL_KEY = "LHC_OAUTH_ACCESS_TOKEN_URL";
    public static final String OAUTH_CA_CERT_KEY = "LHC_OAUTH_CA_CERT";
    public static final String TASK_WORKER_ID_KEY = "LHW_TASK_WORKER_ID";
    public static final String TASK_WORKER_VERSION_KEY = "LHW_TASK_WORKER_VERSION";
    public static final String NUM_WORKER_THREADS_KEY = "LHW_NUM_WORKER_THREADS";
    public static final String INFLIGHT_TASKS_KEY = "LHC_INFLIGHT_TASKS";

    private final String apiBootstrapHost;
    private final int apiBootstrapPort;
    private final String apiProtocol;
    private final TenantId tenantId;
    private final long keepaliveTimeMs;
    private final long keepaliveTimeoutMs;

    @Getter(AccessLevel.NONE)
    private final boolean retryOnResourceExhausted;

    private final Optional<Path> caCert;
    private final Optional<Path> clientCert;
    private final Optional<Path> clientKey;

    @Getter(AccessLevel.PACKAGE)
    private final Optional<OAuthConfig> oauthConfig;

    /** Empty when the worker should generate its own identity. */
    private final Optional<String> taskWorkerId;

    private final String taskWorkerVersion;
    private final int workerThreads;
    private final int inflightTasks;
    private final LHTypeAdapterRegistry typeAdapterRegistry;
    private final List<ClientInterceptor> clientInterceptors;

    private LHConfig(Builder builder) {
        Properties props = builder.source.toProperties();
        apiBootstrapHost = value(props, API_HOST_KEY, "localhost");
        apiBootstrapPort = (int) positiveNumber(props, API_PORT_KEY, 2023, 65535);
        apiProtocol = value(props, API_PROTOCOL_KEY, "PLAINTEXT");
        if (!apiProtocol.equals("PLAINTEXT") && !apiProtocol.equals("TLS")) {
            throw new IllegalArgumentException(API_PROTOCOL_KEY + " must be PLAINTEXT or TLS");
        }
        tenantId = TenantId.newBuilder()
                .setId(value(props, TENANT_ID_KEY, "default"))
                .build();
        keepaliveTimeMs = positiveNumber(props, GRPC_KEEPALIVE_TIME_MS_KEY, 45000, Long.MAX_VALUE);
        keepaliveTimeoutMs = positiveNumber(props, GRPC_KEEPALIVE_TIMEOUT_MS_KEY, 5000, Long.MAX_VALUE);
        String retry = value(props, GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, "true");
        if (!retry.equalsIgnoreCase("true") && !retry.equalsIgnoreCase("false")) {
            throw new IllegalArgumentException(GRPC_RESOURCE_EXHAUSTED_RETRY_KEY + " must be true or false");
        }
        retryOnResourceExhausted = Boolean.parseBoolean(retry);

        caCert = path(props, CA_CERT_KEY);
        clientCert = path(props, CLIENT_CERT_KEY);
        clientKey = path(props, CLIENT_KEY_KEY);
        if (clientCert.isPresent() != clientKey.isPresent()) {
            throw new IllegalArgumentException(CLIENT_CERT_KEY + " and " + CLIENT_KEY_KEY + " must be set together");
        }
        if (apiProtocol.equals("PLAINTEXT") && (caCert.isPresent() || clientCert.isPresent())) {
            throw new IllegalArgumentException(API_PROTOCOL_KEY + " must be TLS when gRPC certificates are configured");
        }
        oauthConfig = readOAuthConfig(props);

        taskWorkerId = Optional.ofNullable(value(props, TASK_WORKER_ID_KEY, null));
        taskWorkerVersion = Objects.toString(props.get(TASK_WORKER_VERSION_KEY), "");
        workerThreads = (int) positiveNumber(props, NUM_WORKER_THREADS_KEY, 2, Integer.MAX_VALUE);
        inflightTasks = (int) positiveNumber(props, INFLIGHT_TASKS_KEY, 1, Integer.MAX_VALUE);
        typeAdapterRegistry = LHTypeAdapterRegistry.from(builder.adapters);
        clientInterceptors = List.copyOf(builder.interceptors);
    }

    /** Whether unary calls should retry RESOURCE_EXHAUSTED responses. */
    public boolean shouldRetryOnResourceExhausted() {
        return retryOnResourceExhausted;
    }

    /** Whether OAuth client credentials are configured. */
    public boolean isOauth() {
        return oauthConfig.isPresent();
    }

    private static String value(Properties props, String key, String fallback) {
        String value = Objects.toString(props.get(key), fallback);
        if (value != null && value.isBlank()) {
            throw new IllegalArgumentException(key + " must not be blank");
        }
        return value;
    }

    private static Optional<Path> path(Properties props, String key) {
        String path = value(props, key, null);
        if (path == null) return Optional.empty();
        try {
            return Optional.of(Path.of(path));
        } catch (InvalidPathException ignored) {
            // InvalidPathException includes the raw input in its message.
            throw new IllegalArgumentException(key + " must be a valid file path");
        }
    }

    private static long positiveNumber(Properties props, String key, long fallback, long max) {
        String value = value(props, key, null);
        if (value == null) return fallback;
        long number;
        try {
            number = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(key + " must be an integer", e);
        }
        if (number < 1 || number > max) {
            throw new IllegalArgumentException(key + " must be between 1 and " + max);
        }
        return number;
    }

    private static Optional<OAuthConfig> readOAuthConfig(Properties props) {
        String id = value(props, OAUTH_CLIENT_ID_KEY, null);
        String secret = value(props, OAUTH_CLIENT_SECRET_KEY, null);
        String url = value(props, OAUTH_ACCESS_TOKEN_URL_KEY, null);
        var ca = path(props, OAUTH_CA_CERT_KEY);
        if (id == null && secret == null && url == null && ca.isEmpty()) return Optional.empty();
        if (id == null || secret == null || url == null) {
            throw new IllegalArgumentException(OAUTH_CLIENT_ID_KEY + ", " + OAUTH_CLIENT_SECRET_KEY + " and "
                    + OAUTH_ACCESS_TOKEN_URL_KEY + " must be set together");
        }
        return Optional.of(new OAuthConfig(
                id, secret, tokenEndpoint(url), ca.map(Path::toFile).orElse(null)));
    }

    private static URI tokenEndpoint(String url) {
        try {
            URI endpoint = new URI(url);
            int port = endpoint.getPort();
            if (endpoint.getHost() != null
                    && (port == -1 || (port >= 1 && port <= 65535))
                    && endpoint.getRawFragment() == null
                    && ("https".equalsIgnoreCase(endpoint.getScheme())
                            || "http".equalsIgnoreCase(endpoint.getScheme()))) {
                return endpoint;
            }
        } catch (URISyntaxException ignored) {
            // The parser's exception includes the supplied URL, which may contain credentials.
        }
        throw new IllegalArgumentException(OAUTH_ACCESS_TOKEN_URL_KEY
                + " must be an HTTP or HTTPS URL without a fragment and with a valid port if specified");
    }

    /** Creates an empty builder. Environment variables are loaded only when requested. */
    public static Builder newBuilder() {
        return new Builder();
    }

    /** Combines sources in order. Later values override earlier values for the same key. */
    public static final class Builder {
        private final ConfigSource source = ConfigSource.newSource("LHC_", "LHW_");
        private final Map<Class<?>, LHTypeAdapter<?>> adapters = new LinkedHashMap<>();
        private final List<ClientInterceptor> interceptors = new ArrayList<>();

        private Builder() {}

        /** Captures client and worker keys and values as strings at load time. */
        public Builder loadFromMap(Map<?, ?> values) {
            Map<String, String> snapshot = new HashMap<>();
            if (values instanceof Properties properties) {
                // Include inherited defaults, then let explicit entries (including non-strings) win.
                for (String name : properties.stringPropertyNames()) {
                    if (isConfigKey(name)) {
                        snapshot.put(name, properties.getProperty(name));
                    }
                }
            }
            values.forEach((key, value) -> {
                String name = Objects.toString(key, "");
                if (isConfigKey(name)) {
                    snapshot.put(name, Objects.requireNonNull(value, name).toString());
                }
            });
            source.loadFromMap(snapshot);
            return this;
        }

        private static boolean isConfigKey(String name) {
            return name.startsWith("LHC_") || name.startsWith("LHW_");
        }

        /** Loads inherited string defaults and explicitly supplied properties. */
        public Builder loadFromProperties(Properties properties) {
            return loadFromMap(properties);
        }

        public Builder loadFromConfigSource(ConfigSource configSource) {
            return loadFromProperties(configSource.toProperties());
        }

        /** Merges settings only after the entire file has been read successfully. */
        public Builder loadFromPropertiesFile(Path path) {
            return loadFromConfigSource(ConfigSource.newSource().loadFromPropertiesFile(path));
        }

        public Builder loadFromPropertiesFile(String path) {
            return loadFromPropertiesFile(Path.of(path));
        }

        public Builder loadFromPropertiesFile(File file) {
            return loadFromPropertiesFile(file.toPath());
        }

        public Builder loadFromEnvVariables() {
            source.loadFromEnvVariables();
            return this;
        }

        /** Registers an adapter, rejecting missing or duplicate Java types immediately. */
        public Builder addTypeAdapter(LHTypeAdapter<?> adapter) {
            Objects.requireNonNull(adapter, "adapter");
            Class<?> type = adapter.getTypeClass();
            if (type == null) {
                throw new IllegalArgumentException("An adapter must declare its Java type");
            }
            if (adapters.putIfAbsent(type, adapter) != null) {
                throw new IllegalArgumentException("An adapter for " + type.getName() + " is already registered");
            }
            return this;
        }

        /** Appends an interceptor to the ordered list of registrations. */
        public Builder addClientInterceptor(ClientInterceptor interceptor) {
            interceptors.add(Objects.requireNonNull(interceptor, "interceptor"));
            return this;
        }

        /** Validates the current values and creates an independent settings snapshot. */
        public LHConfig build() {
            return new LHConfig(this);
        }
    }
}
