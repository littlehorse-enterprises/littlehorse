package io.littlehorse.sdk.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;

import io.grpc.ClientInterceptor;
import io.littlehorse.sdk.common.adapter.LHStringAdapter;
import io.littlehorse.sdk.common.config.ConfigSource;
import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

class ImmutableLHConfigTest {
    @Test
    void acceptsTheSamePropertyKeysAsLegacyConfig() throws ReflectiveOperationException {
        var legacy = io.littlehorse.sdk.common.config.LHConfig.class;
        for (var field : legacy.getFields()) {
            if (field.getName().endsWith("_KEY")) {
                assertThat(LHConfig.class.getField(field.getName()).get(null)).isEqualTo(field.get(null));
            }
        }
    }

    @Test
    void matchesLegacyDefaultsWithoutGeneratingAWorkerId() {
        var legacy = io.littlehorse.sdk.common.config.LHConfig.newBuilder().build();
        var config = LHConfig.newBuilder().build();

        assertThat(config.getApiBootstrapHost()).isEqualTo(legacy.getApiBootstrapHost());
        assertThat(config.getApiBootstrapPort()).isEqualTo(legacy.getApiBootstrapPort());
        assertThat(config.getApiProtocol()).isEqualTo(legacy.getApiProtocol());
        assertThat(config.getTenantId()).isEqualTo(legacy.getTenantId());
        assertThat(config.getKeepaliveTimeMs()).isEqualTo(legacy.getKeepaliveTimeMs());
        assertThat(config.getKeepaliveTimeoutMs()).isEqualTo(legacy.getKeepaliveTimeoutMs());
        assertThat(config.shouldRetryOnResourceExhausted()).isEqualTo(legacy.shouldRetryOnResourceExhausted());
        assertThat(config.getWorkerThreads()).isEqualTo(legacy.getWorkerThreads());
        assertThat(config.getInflightTasks()).isEqualTo(legacy.getInflightTasks());
        assertThat(config.getTaskWorkerVersion()).isEqualTo(legacy.getTaskWorkerVersion());
        assertThat(config.getTaskWorkerId()).isEmpty();
        assertThat(config.isOauth()).isFalse();
    }

    @Test
    @SetEnvironmentVariable(key = "LHW_TASK_WORKER_VERSION", value = "from-env")
    void loadsOnlyRequestedSourcesInOrder(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("worker.properties");
        Files.writeString(file, "LHC_API_HOST=from-file\nLHW_TASK_WORKER_VERSION=from-file\n");
        var source = ConfigSource.newSource("LHC_")
                .loadFromMap(Map.of("LHC_API_PORT", 1234, "LHW_TASK_WORKER_ID", "ignored"));
        var builder = LHConfig.newBuilder().loadFromPropertiesFile(file).loadFromConfigSource(source);
        var first = builder.build();
        assertThat(first.getTaskWorkerVersion()).isEqualTo("from-file");
        assertThat(first.getApiBootstrapHost()).isEqualTo("from-file");
        assertThat(first.getApiBootstrapPort()).isEqualTo(1234);
        assertThat(first.getTaskWorkerId()).isEmpty();

        var second = builder.loadFromEnvVariables()
                .loadFromMap(Map.of("LHC_API_HOST", "from-map"))
                .build();
        assertThat(second.getTaskWorkerVersion()).isEqualTo("from-env");
        assertThat(second.getApiBootstrapHost()).isEqualTo("from-map");
    }

    @Test
    void failedPropertiesFileLoadLeavesBuilderUnchanged(@TempDir Path dir) throws IOException {
        var builder = LHConfig.newBuilder().loadFromMap(Map.of(LHConfig.API_HOST_KEY, "original"));
        Path file = dir.resolve("malformed.properties");
        Files.writeString(file, "LHC_API_HOST=partial\nLHW_TASK_WORKER_ID=partial\nLHC_TENANT_ID=\\uZZZZ\n");

        assertThatThrownBy(() -> builder.loadFromPropertiesFile(file)).isInstanceOf(IllegalArgumentException.class);

        var config = builder.build();
        assertThat(config.getApiBootstrapHost()).isEqualTo("original");
        assertThat(config.getTaskWorkerId()).isEmpty();
    }

    @Test
    void loadsInheritedPropertiesBeforeExplicitEntriesAndSnapshotsBoth() {
        var defaults = new Properties();
        defaults.setProperty(LHConfig.API_HOST_KEY, "inherited");
        defaults.setProperty(LHConfig.API_PROTOCOL_KEY, "TLS");
        defaults.setProperty(LHConfig.API_PORT_KEY, "2023");
        var props = new Properties(defaults);
        props.put(LHConfig.API_PORT_KEY, 2443);
        props.put(LHConfig.GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, false);

        var builder = LHConfig.newBuilder()
                .loadFromMap(Map.of(LHConfig.API_HOST_KEY, "earlier"))
                .loadFromProperties(props);
        defaults.clear();
        props.clear();
        var config = builder.build();
        assertThat(config.getApiBootstrapHost()).isEqualTo("inherited");
        assertThat(config.getApiProtocol()).isEqualTo("TLS");
        assertThat(config.getApiBootstrapPort()).isEqualTo(2443);
        assertThat(config.shouldRetryOnResourceExhausted()).isFalse();
        assertThat(builder.loadFromMap(Map.of(LHConfig.API_HOST_KEY, "later"))
                        .build()
                        .getApiBootstrapHost())
                .isEqualTo("later");
    }

    @Test
    void snapshotsMutableKeysAndValuesWhenLoadingEachSource() {
        var host = new StringBuilder("before");
        var key = new StringBuilder(LHConfig.TENANT_ID_KEY);
        var version = new StringBuilder("v1");
        var source = ConfigSource.newSource().loadFromMap(Map.of(LHConfig.TASK_WORKER_VERSION_KEY, version));
        var builder = LHConfig.newBuilder()
                .loadFromMap(Map.of(LHConfig.API_HOST_KEY, host, key, "tenant"))
                .loadFromConfigSource(source);

        host.append("-changed");
        key.append("-changed");
        version.append("-changed");
        var config = builder.build();
        assertThat(config.getApiBootstrapHost()).isEqualTo("before");
        assertThat(config.getTenantId().getId()).isEqualTo("tenant");
        assertThat(config.getTaskWorkerVersion()).isEqualTo("v1");
    }

    @Test
    void ignoresUnrelatedNullMapEntries() {
        var values = new HashMap<String, Object>();
        values.put("UNRELATED", null);
        values.put(LHConfig.API_PORT_KEY, 2443);
        assertThat(LHConfig.newBuilder().loadFromMap(values).build().getApiBootstrapPort())
                .isEqualTo(2443);
    }

    @Test
    void snapshotsBuilderAndInputValues() {
        var host = new StringBuilder("first");
        var props = new Properties();
        props.put(LHConfig.API_HOST_KEY, host);
        props.put(LHConfig.TENANT_ID_KEY, "tenant");
        var builder = LHConfig.newBuilder().loadFromProperties(props);
        var first = builder.build();

        props.clear();
        host.append("-modified");
        assertThat(builder.build().getApiBootstrapHost()).isEqualTo("first");
        var second = builder.loadFromMap(Map.ofEntries(
                        Map.entry(LHConfig.API_HOST_KEY, "second"),
                        Map.entry(LHConfig.TASK_WORKER_ID_KEY, "worker"),
                        Map.entry(LHConfig.NUM_WORKER_THREADS_KEY, 4),
                        Map.entry(LHConfig.INFLIGHT_TASKS_KEY, 6),
                        Map.entry(LHConfig.GRPC_KEEPALIVE_TIME_MS_KEY, 30000L),
                        Map.entry(LHConfig.GRPC_KEEPALIVE_TIMEOUT_MS_KEY, 7500L),
                        Map.entry(LHConfig.GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, false)))
                .build();
        assertThat(first.getApiBootstrapHost()).isEqualTo("first");
        assertThat(first.getTaskWorkerId()).isEmpty();
        assertThat(first.shouldRetryOnResourceExhausted()).isTrue();
        assertThat(second.getTenantId().getId()).isEqualTo("tenant");
        assertThat(second.getApiBootstrapHost()).isEqualTo("second");
        assertThat(second.getTaskWorkerId()).contains("worker");
        assertThat(second.getWorkerThreads()).isEqualTo(4);
        assertThat(second.getInflightTasks()).isEqualTo(6);
        assertThat(second.getKeepaliveTimeMs()).isEqualTo(30000);
        assertThat(second.getKeepaliveTimeoutMs()).isEqualTo(7500);
        assertThat(second.shouldRetryOnResourceExhausted()).isFalse();
    }

    @Test
    void snapshotsRegistrationsAndPreservesInterceptorOrder() {
        var adapter = mock(LHStringAdapter.class);
        doReturn(UUID.class).when(adapter).getTypeClass();
        var metrics = mock(ClientInterceptor.class);
        var tracing = mock(ClientInterceptor.class);
        var builder = LHConfig.newBuilder().addClientInterceptor(metrics);
        var first = builder.build();
        var second =
                builder.addClientInterceptor(tracing).addTypeAdapter(adapter).build();

        assertThat(first.getClientInterceptors()).containsExactly(metrics);
        assertThat(first.getTypeAdapterRegistry().asMap()).isEmpty();
        assertThat(second.getClientInterceptors()).containsExactly(metrics, tracing);
        assertThat(second.getTypeAdapterRegistry().getForClass(UUID.class)).contains(adapter);
        assertThatThrownBy(() -> second.getClientInterceptors().clear())
                .isInstanceOf(UnsupportedOperationException.class);
        assertThatThrownBy(() -> second.getTypeAdapterRegistry().asMap().clear())
                .isInstanceOf(UnsupportedOperationException.class);
    }

    @Test
    void rejectsDuplicateAdaptersWithoutReplacingTheOriginalOrBreakingLaterBuilds() {
        var original = mock(LHStringAdapter.class);
        var duplicate = mock(LHStringAdapter.class);
        doReturn(UUID.class).when(original).getTypeClass();
        doReturn(UUID.class).when(duplicate).getTypeClass();
        var builder = LHConfig.newBuilder().addTypeAdapter(original);

        assertThatThrownBy(() -> builder.addTypeAdapter(duplicate))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(UUID.class.getName());
        assertThat(builder.build().getTypeAdapterRegistry().getForClass(UUID.class))
                .contains(original);
    }

    @Test
    void rejectsAdaptersWithoutATypeBeforeChangingTheBuilder() {
        var builder = LHConfig.newBuilder();
        var missingType = mock(LHStringAdapter.class);
        assertThatThrownBy(() -> builder.addTypeAdapter(missingType)).isInstanceOf(IllegalArgumentException.class);
        assertThat(builder.build().getTypeAdapterRegistry().asMap()).isEmpty();
    }

    @Test
    void requiresTlsForGrpcCertificatesEvenWhenProtocolIsOmitted() {
        var ca = LHConfig.newBuilder().loadFromMap(Map.of(LHConfig.CA_CERT_KEY, "ca.pem"));
        var mtls = LHConfig.newBuilder()
                .loadFromMap(Map.of(
                        LHConfig.API_PROTOCOL_KEY, "PLAINTEXT",
                        LHConfig.CLIENT_CERT_KEY, "cert.pem",
                        LHConfig.CLIENT_KEY_KEY, "key.pem"));

        for (var builder : List.of(ca, mtls)) {
            assertThatThrownBy(builder::build)
                    .isInstanceOf(IllegalArgumentException.class)
                    .hasMessageContaining(LHConfig.API_PROTOCOL_KEY);
            assertThat(builder.loadFromMap(Map.of(LHConfig.API_PROTOCOL_KEY, "TLS"))
                            .build()
                            .getApiProtocol())
                    .isEqualTo("TLS");
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void allowsOAuthCaWithPlaintextGrpc(boolean explicitPlaintext, @TempDir Path dir) {
        var oauthCa = dir.resolve("oauth-ca.pem");
        var builder = LHConfig.newBuilder()
                .loadFromMap(Map.of(
                        LHConfig.OAUTH_CLIENT_ID_KEY, "client",
                        LHConfig.OAUTH_CLIENT_SECRET_KEY, "test-secret",
                        LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, "https://example.invalid/token",
                        LHConfig.OAUTH_CA_CERT_KEY, oauthCa));
        if (explicitPlaintext) {
            builder.loadFromMap(Map.of(LHConfig.API_PROTOCOL_KEY, "PLAINTEXT"));
        }

        var config = builder.build();
        assertThat(config.getApiProtocol()).isEqualTo("PLAINTEXT");
        assertThat(config.getCaCert()).isEmpty();
        assertThat(config.getOauthConfig().orElseThrow().getCaCert()).isEqualTo(oauthCa.toFile());
    }

    @Test
    void capturesTlsAndOAuthSettingsWithoutReadingCertificates(@TempDir Path dir) {
        var ca = dir.resolve("ca.pem");
        var cert = dir.resolve("client.pem");
        var key = dir.resolve("key.pem");
        var oauthCa = dir.resolve("oauth-ca.pem");
        var endpoint = URI.create("https://example.invalid/token");
        var config = LHConfig.newBuilder()
                .loadFromMap(Map.of(
                        LHConfig.API_PROTOCOL_KEY, "TLS",
                        LHConfig.CA_CERT_KEY, ca,
                        LHConfig.CLIENT_CERT_KEY, cert,
                        LHConfig.CLIENT_KEY_KEY, key,
                        LHConfig.OAUTH_CLIENT_ID_KEY, "client",
                        LHConfig.OAUTH_CLIENT_SECRET_KEY, "test-secret",
                        LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, endpoint,
                        LHConfig.OAUTH_CA_CERT_KEY, oauthCa))
                .build();

        assertThat(config.getApiProtocol()).isEqualTo("TLS");
        assertThat(config.getCaCert()).contains(ca);
        assertThat(config.getClientCert()).contains(cert);
        assertThat(config.getClientKey()).contains(key);
        assertThat(config.isOauth()).isTrue();
        var oauth = config.getOauthConfig().orElseThrow();
        assertThat(oauth.getTokenEndpointURI()).isEqualTo(endpoint);
        assertThat(oauth.getClientId()).isEqualTo("client");
        assertThat(oauth.getClientSecret()).isEqualTo("test-secret");
        assertThat(oauth.getCaCert()).isEqualTo(oauthCa.toFile());
        assertThat(config.toString()).doesNotContain("test-secret");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                LHConfig.CA_CERT_KEY,
                LHConfig.CLIENT_CERT_KEY,
                LHConfig.CLIENT_KEY_KEY,
                LHConfig.OAUTH_CA_CERT_KEY
            })
    void invalidCredentialPathsReportOnlyTheSettingName(String key) {
        var builder = LHConfig.newBuilder().loadFromMap(Map.of(key, "sensitive\0path"));
        assertThatThrownBy(builder::build)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(key)
                .hasMessageNotContaining("sensitive")
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "relative/token",
                "file:///token",
                "https://invalid host/token?secret=sensitive",
                "https://example.invalid:0/token",
                "https://example.invalid:65536/token",
                "https://example.invalid/token#sensitive",
                "https://example.invalid/token#"
            })
    void rejectsInvalidTokenEndpointsWithoutEchoingCredentials(String endpoint) {
        var builder = LHConfig.newBuilder()
                .loadFromMap(Map.of(
                        LHConfig.OAUTH_CLIENT_ID_KEY, "client",
                        LHConfig.OAUTH_CLIENT_SECRET_KEY, "test-secret",
                        LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, endpoint));

        assertThatThrownBy(builder::build)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY)
                .hasMessageNotContaining("sensitive")
                .hasMessageNotContaining("test-secret")
                .hasNoCause();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://localhost:1/token", "https://example.invalid:65535/token?tenant=a%23b"})
    void keepsValidTokenEndpointPortsAndQueries(String endpoint) {
        var config = LHConfig.newBuilder()
                .loadFromMap(Map.of(
                        LHConfig.OAUTH_CLIENT_ID_KEY, "client",
                        LHConfig.OAUTH_CLIENT_SECRET_KEY, "test-secret",
                        LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, endpoint))
                .build();

        assertThat(config.getOauthConfig().orElseThrow().getTokenEndpointURI()).isEqualTo(URI.create(endpoint));
    }

    @ParameterizedTest
    @CsvSource({
        "LHC_API_HOST, ''",
        "LHC_API_PORT, 0",
        "LHC_API_PORT, 65536",
        "LHC_API_PORT, invalid",
        "LHC_API_PROTOCOL, invalid",
        "LHC_GRPC_KEEPALIVE_TIME_MS, -1",
        "LHC_GRPC_KEEPALIVE_TIMEOUT_MS, 0",
        "LHC_GRPC_RESOURCE_EXHAUSTED_RETRY, typo",
        "LHW_NUM_WORKER_THREADS, 2147483648",
        "LHC_INFLIGHT_TASKS, 0",
        "LHC_CLIENT_KEY, key.pem",
        "LHC_CLIENT_CERT, cert.pem",
        "LHC_OAUTH_CLIENT_SECRET, test-secret"
    })
    void rejectsInvalidSettingsAtBuildTime(String key, String value) {
        var builder = LHConfig.newBuilder().loadFromMap(Map.of(key, value));
        assertThatThrownBy(builder::build)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining(key)
                .hasMessageNotContaining("test-secret");
    }
}
