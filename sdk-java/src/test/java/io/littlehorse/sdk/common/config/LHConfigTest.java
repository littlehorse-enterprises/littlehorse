package io.littlehorse.sdk.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.*;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientInterceptor;
import io.littlehorse.sdk.common.adapter.LHStringAdapter;
import io.littlehorse.sdk.common.proto.LittleHorseGrpc;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.stream.Collectors;
import net.datafaker.Faker;
import org.assertj.core.util.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

public class LHConfigTest {

    public static final String LHW_TASK_WORKER_VERSION = "LHW_TASK_WORKER_VERSION";
    public static final String EXPECTED_VERSION = "v1.0.2";

    Faker faker = new Faker();

    @Test
    void builderLoadsPropertiesFromAnotherSource() {
        var source = ConfigSource.newSource().loadFromMap(Map.of(LHConfig.TASK_WORKER_ID_KEY, "worker-a"));
        assertThat(LHConfig.newBuilder().loadFromConfigSource(source).build().getTaskWorkerId())
                .isEqualTo("worker-a");
    }

    @Test
    void rejectsAnAdapterWithoutAType() {
        var adapter = mock(LHStringAdapter.class);
        assertThrows(IllegalArgumentException.class, () -> LHConfig.newBuilder().addTypeAdapter(adapter));
    }

    @Test
    void builtConfigsKeepTheirInterceptorsEvenWhenRetriesAreDisabled() {
        var builder = LHConfig.newBuilder().loadFromMap(Map.of(LHConfig.GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, "false"));
        var before = builder.build();
        var interceptor = mock(ClientInterceptor.class);
        var after = builder.addClientInterceptor(interceptor).build();
        var channel = mock(Channel.class);
        var method = LittleHorseGrpc.getGetTaskDefMethod();
        before.applyInterceptors(channel).newCall(method, CallOptions.DEFAULT);
        verifyNoInteractions(interceptor);
        after.applyInterceptors(channel).newCall(method, CallOptions.DEFAULT);
        verify(interceptor).interceptCall(method, CallOptions.DEFAULT, channel);
    }

    @Test
    void legacyConstructorsUseTheSamePropertiesAsTheBuilder(@TempDir Path dir) throws IOException {
        var file = dir.resolve("worker.properties");
        var properties = new Properties();
        properties.setProperty(LHConfig.TASK_WORKER_ID_KEY, "legacy-worker");
        try (var writer = java.nio.file.Files.newBufferedWriter(file)) {
            properties.store(writer, null);
        }
        for (var config : List.of(
                new LHConfig(properties),
                new LHConfig(file),
                new LHConfig(file.toString()),
                new LHConfig(Map.of(LHConfig.TASK_WORKER_ID_KEY, "legacy-worker")),
                LHConfig.newBuilder().loadFromProperties(properties).build())) {
            assertThat(config.getTaskWorkerId()).isEqualTo("legacy-worker");
            assertThat(config.getTypeAdapterRegistry().asMap()).isEmpty();
        }
    }

    @Test
    void getRandomIdIfItIsUnset() {
        LHConfig config = new LHConfig();

        String result = config.getTaskWorkerId();

        assertThat(result).matches("worker-[a-z0-9]{32}");
    }

    @Test
    void skipSettingRandomIdIfItIsProvided() {
        String expectedClientId = faker.app().name();

        Properties properties = new Properties();
        properties.put(LHConfig.TASK_WORKER_ID_KEY, expectedClientId);

        LHConfig config = new LHConfig(properties);

        String result = config.getTaskWorkerId();

        assertThat(result).isEqualTo(expectedClientId);
    }

    @Test
    @SetEnvironmentVariable(key = "LHW_TASK_WORKER_VERSION", value = "v1.0.2")
    void getTaskWorkerVersionFromEnvVariable() {
        LHConfig config = new LHConfig();

        String result = config.getTaskWorkerVersion();

        assertEquals("v1.0.2", result);
    }

    @Test
    void setEmptyTaskWorkerVersionIfEnvVariableDoesNotExist() {
        LHConfig config = new LHConfig();

        String result = config.getTaskWorkerVersion();

        assertEquals("", result);
    }

    @Test
    void setDefaultProtocol() {
        LHConfig config = new LHConfig();
        assertEquals("PLAINTEXT", config.getApiProtocol());
    }

    @Test
    @SetEnvironmentVariable(key = "LHC_API_PROTOCOL", value = "INVALID")
    void throwsExceptionIfInvalid() {
        LHConfig config = new LHConfig();
        assertThrows(IllegalArgumentException.class, config::getApiProtocol);
    }

    @Test
    void getOnlyOneRandomId() {
        LHConfig config = new LHConfig();

        String result1 = config.getTaskWorkerId();
        String result2 = config.getTaskWorkerId();

        assertThat(result1).isEqualTo(result2);
    }

    @Test
    void haveAllConfigs() {
        assertThat(LHConfig.configNames().size()).isEqualTo(LHConfig.ConfigKeys.values().length);
    }

    @Test
    void shouldThrowAnExceptionIfTryToModifyConfigNames() {
        assertThrows(UnsupportedOperationException.class, () -> LHConfig.configNames()
                .add(faker.regexify("[a-z]{10}")));
    }

    @Test
    void shouldExportAllConfigs() {
        List<String> keys =
                Arrays.stream(LHConfig.ConfigKeys.values()).map(Enum::name).collect(Collectors.toList());
        assertThat(LHConfig.configNames()).containsExactlyInAnyOrderElementsOf(keys);
    }

    @Test
    void shouldUseDefaultTenantByDefault() {
        LHConfig defaultConfig = new LHConfig(Map.of());
        assertThat(defaultConfig.getTenantId().getId()).isEqualTo("default");
    }

    @Test
    void shouldEnableResourceExhaustedRetryByDefault() {
        LHConfig defaultConfig = new LHConfig(Map.of());

        assertThat(defaultConfig.shouldRetryOnResourceExhausted()).isTrue();
    }

    @Test
    void shouldAllowDisablingResourceExhaustedRetry() {
        LHConfig config = new LHConfig(Map.of(LHConfig.GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, "false"));

        assertThat(config.shouldRetryOnResourceExhausted()).isFalse();
    }

    @Test
    @SetEnvironmentVariable(key = LHW_TASK_WORKER_VERSION, value = EXPECTED_VERSION)
    void shouldReadEnvWithBuilder() {
        LHConfig lhConfig = LHConfig.newBuilder().loadFromEnvVariables().build();

        assertThat(lhConfig.getTaskWorkerVersion()).isEqualTo(EXPECTED_VERSION);
    }

    @Test
    @SetEnvironmentVariable(key = LHW_TASK_WORKER_VERSION, value = EXPECTED_VERSION)
    void shouldLoadFileFirstAndThenTheEnvVariables() throws IOException {
        Properties expected = new Properties();
        expected.put(LHW_TASK_WORKER_VERSION, "VALUE FROM FILE");
        File temporaryFile = Files.newTemporaryFile();
        expected.store(new FileWriter(temporaryFile), "tests");

        LHConfig lhConfig = LHConfig.newBuilder()
                .loadFromPropertiesFile(temporaryFile)
                .loadFromEnvVariables()
                .build();

        assertThat(lhConfig.getTaskWorkerVersion()).isEqualTo(EXPECTED_VERSION);
    }
}
