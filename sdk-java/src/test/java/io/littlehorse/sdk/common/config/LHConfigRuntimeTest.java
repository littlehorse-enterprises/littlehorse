package io.littlehorse.sdk.common.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.*;

import io.grpc.CallCredentials.MetadataApplier;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.Metadata;
import io.grpc.stub.AbstractStub;
import io.littlehorse.sdk.common.auth.OAuthClient;
import io.littlehorse.sdk.common.auth.TokenStatus;
import io.littlehorse.sdk.common.proto.TenantId;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class LHConfigRuntimeTest {
    private static final Map<String, Object> OAUTH_SETTINGS = Map.of(
            LHConfig.OAUTH_CLIENT_ID_KEY, "client",
            LHConfig.OAUTH_CLIENT_SECRET_KEY, "test-secret",
            LHConfig.OAUTH_ACCESS_TOKEN_URL_KEY, "https://example.invalid/token",
            LHConfig.TENANT_ID_KEY, "default-tenant");

    @Test
    void reusesChannelsAcrossStubTypesOnlyWithinOneConfigAndEndpoint() {
        var builder = LHConfig.newBuilder()
                .loadFromMap(Map.of(LHConfig.API_HOST_KEY, "bootstrap", LHConfig.API_PORT_KEY, "2023"));
        var config = builder.build();
        var other = builder.build();

        try (var factory = mockStatic(ManagedChannelBuilder.class)) {
            var channelBuilder = mockChannels(factory);

            var channel = config.getBlockingStub().getChannel();
            assertThat(config.getAsyncStub().getChannel()).isSameAs(channel);
            assertThat(config.getFutureStub("bootstrap", 2023).getChannel()).isSameAs(channel);
            assertThat(config.getAsyncStub("worker", 2023).getChannel()).isNotSameAs(channel);
            assertThat(config.getBlockingStub("bootstrap", 2024).getChannel()).isNotSameAs(channel);
            assertThat(other.getFutureStub().getChannel()).isNotSameAs(channel);
            verify(channelBuilder, times(4)).build();
        }
    }

    @Test
    void firstOAuthCheckDoesNotRequireTheConfigMonitorWhenLookupIsUnsynchronized() throws Exception {
        var config = new LHConfig(Map.of()) {
            @Override
            protected String getOrSetDefault(String key, String defaultVal) {
                return props.getProperty(key, defaultVal);
            }
        };

        synchronized (config) {
            var future = CompletableFuture.supplyAsync(config::isOauth);
            assertThat(future.get(5, TimeUnit.SECONDS)).isFalse();
        }
    }

    @Test
    void cachedStubWithExplicitTenantDoesNotRequireTheConfigMonitor() throws Exception {
        var config = new LHConfig(Map.of()) {
            @Override
            public boolean isOauth() {
                return false;
            }
        };
        var tenant = TenantId.newBuilder().setId("tenant").build();
        try (var factory = mockStatic(ManagedChannelBuilder.class)) {
            mockChannels(factory);
            var channel = config.getBlockingStub("worker", 2023, tenant).getChannel();
            // This overload and OAuth override avoid synchronized default lookups.
            synchronized (config) {
                var future = CompletableFuture.supplyAsync(() -> config.getFutureStub("worker", 2023, tenant));
                assertThat(future.get(5, TimeUnit.SECONDS).getChannel()).isSameAs(channel);
            }
        }
    }

    @Test
    void retriesChannelCreationAfterALazyConfigurationFailure() {
        var config = new LHConfig(Map.of()) {
            private boolean first = true;

            @Override
            public String getApiProtocol() {
                if (first) {
                    first = false;
                    throw new IllegalArgumentException("protocol unavailable");
                }
                return super.getApiProtocol();
            }
        };
        try (var factory = mockStatic(ManagedChannelBuilder.class)) {
            var builder = mockChannels(factory);
            assertThatThrownBy(config::getBlockingStub).hasMessage("protocol unavailable");
            assertThat(config.getFutureStub().getChannel())
                    .isSameAs(config.getBlockingStub().getChannel());
            verify(builder).build();
        }
    }

    @Test
    void requestingAStubDuringSubclassSetupFailsBeforeCreatingATransport() {
        try (var factory = mockStatic(ManagedChannelBuilder.class)) {
            mockChannels(factory);
            assertThatThrownBy(() -> new LHConfig(Map.of()) {
                        @Override
                        protected void doSetup() {
                            getBlockingStub();
                        }
                    })
                    .isInstanceOf(NullPointerException.class);
            factory.verifyNoInteractions();
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void closesOnlyTheFailedTransportAndAllowsRetryAfterInterceptorSetupFails(boolean shutdownFails) {
        var failure = new IllegalStateException("retry settings unavailable");
        var config = new LHConfig(Map.of()) {
            private boolean first = true;

            @Override
            public boolean shouldRetryOnResourceExhausted() {
                if (first) {
                    first = false;
                    throw failure;
                }
                return false;
            }
        };
        try (var factory = mockStatic(ManagedChannelBuilder.class)) {
            var builder = mockChannels(factory);
            var failed = mock(ManagedChannel.class);
            var replacement = mock(ManagedChannel.class);
            when(builder.build()).thenReturn(failed, replacement);
            var cleanupFailure = new IllegalStateException("shutdown failed");
            if (shutdownFails) when(failed.shutdownNow()).thenThrow(cleanupFailure);

            assertThatThrownBy(config::getBlockingStub).isSameAs(failure);
            verify(failed).shutdownNow();
            if (shutdownFails) assertThat(failure.getSuppressed()).containsExactly(cleanupFailure);
            assertThat(config.getAsyncStub().getChannel()).isSameAs(replacement);
            assertThat(config.getFutureStub().getChannel()).isSameAs(replacement);
            verify(builder, times(2)).build();
            verify(replacement, never()).shutdownNow();
        }
    }

    @Test
    void validatesOAuthOnlyWhenUsedAndHonorsSubclassSetup() {
        var incomplete = new LHConfig(Map.of(LHConfig.OAUTH_CLIENT_ID_KEY, "client"));
        assertThatThrownBy(incomplete::isOauth)
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessage("OAuth Configuration is Missing");

        var config = new LHConfig(Map.of()) {
            @Override
            protected void doSetup() {
                assertThat(isOauth()).isFalse();
            }
        };
        assertThat(config.isOauth()).isFalse();
    }

    @Test
    void keepsOAuthClientInitializedDuringSubclassSetup() {
        try (var clients = mockConstruction(OAuthClient.class);
                var factory = mockStatic(ManagedChannelBuilder.class)) {
            mockChannels(factory);
            var config = new LHConfig(OAUTH_SETTINGS) {
                @Override
                protected void doSetup() {
                    assertThat(isOauth()).isTrue();
                }
            };
            assertThat(clients.constructed()).hasSize(1);
            config.getBlockingStub();
            assertThat(clients.constructed()).hasSize(1);
            verifyNoInteractions(clients.constructed().get(0));
        }
    }

    @Test
    void sharesOAuthTokensAcrossStubsButKeepsTenantOverridesLocal() {
        var builder = LHConfig.newBuilder().loadFromMap(OAUTH_SETTINGS);
        try (var clients = mockConstruction(OAuthClient.class, (client, context) -> when(client.getAccessToken())
                        .thenReturn(
                                new TokenStatus("test-token", Instant.now().plusSeconds(3600), "client", null, true)));
                var factory = mockStatic(ManagedChannelBuilder.class)) {
            mockChannels(factory);
            var config = builder.build();
            assertThat(clients.constructed()).isEmpty();
            assertThat(config.isOauth()).isTrue();
            var override = TenantId.newBuilder().setId("other-tenant").build();
            var blocking = config.getBlockingStub();
            var async = config.getAsyncStub("localhost", 2023, override);
            var future = config.getFutureStub("worker", 2024);
            assertThat(clients.constructed()).hasSize(1);
            verifyNoInteractions(clients.constructed().get(0));

            assertCredentials(async, "other-tenant");
            assertCredentials(blocking, "default-tenant");
            assertCredentials(future, "default-tenant");
            verify(clients.constructed().get(0)).getAccessToken();

            assertCredentials(builder.build().getBlockingStub(), "default-tenant");
            assertThat(clients.constructed()).hasSize(2);
            verify(clients.constructed().get(1)).getAccessToken();
        }
    }

    private static ManagedChannelBuilder<?> mockChannels(MockedStatic<ManagedChannelBuilder> factory) {
        var builder = mock(ManagedChannelBuilder.class, RETURNS_SELF);
        when(builder.build()).thenAnswer(call -> mock(ManagedChannel.class));
        factory.when(() -> ManagedChannelBuilder.forAddress(anyString(), anyInt()))
                .thenReturn(builder);
        return builder;
    }

    private static void assertCredentials(AbstractStub<?> stub, String tenant) {
        var applier = mock(MetadataApplier.class);
        stub.getCallOptions().getCredentials().applyRequestMetadata(null, Runnable::run, applier);
        var captured = ArgumentCaptor.forClass(Metadata.class);
        verify(applier).apply(captured.capture());
        var headers = captured.getValue();
        assertThat(headers.get(Metadata.Key.of("tenantId", Metadata.ASCII_STRING_MARSHALLER)))
                .isEqualTo(tenant);
        assertThat(headers.get(Metadata.Key.of("Authorization", Metadata.ASCII_STRING_MARSHALLER)))
                .isEqualTo("Bearer test-token");
    }
}
