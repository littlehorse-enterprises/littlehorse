package io.littlehorse.sdk.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.grpc.CallOptions;
import io.grpc.Channel;
import io.grpc.ClientCall;
import io.grpc.ClientInterceptor;
import io.grpc.MethodDescriptor;
import io.littlehorse.sdk.common.proto.LittleHorseGrpc;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;
import net.datafaker.Faker;
import org.assertj.core.util.Files;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junitpioneer.jupiter.SetEnvironmentVariable;

public class LHConfigTest {

    public static final String LHW_TASK_WORKER_VERSION = "LHW_TASK_WORKER_VERSION";
    public static final String EXPECTED_VERSION = "v1.0.2";

    Faker faker = new Faker();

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

    @ParameterizedTest
    @ValueSource(strings = {"true", "false"})
    void shouldApplyClientInterceptorsRegardlessOfResourceExhaustedRetry(String retry) {
        AtomicInteger interceptedCalls = new AtomicInteger();
        ClientInterceptor interceptor = new ClientInterceptor() {
            @Override
            public <ReqT, RespT> ClientCall<ReqT, RespT> interceptCall(
                    MethodDescriptor<ReqT, RespT> method, CallOptions callOptions, Channel next) {
                interceptedCalls.incrementAndGet();
                return next.newCall(method, callOptions);
            }
        };
        LHConfig config = LHConfig.newBuilder()
                .loadFromMap(Map.of(LHConfig.GRPC_RESOURCE_EXHAUSTED_RETRY_KEY, retry))
                .addClientInterceptor(interceptor)
                .build();

        config.getBlockingStub().getChannel().newCall(LittleHorseGrpc.getGetServerVersionMethod(), CallOptions.DEFAULT);

        assertThat(interceptedCalls).hasValue(1);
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
