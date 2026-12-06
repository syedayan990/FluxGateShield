package in.FluxGateShield.Gateway.Event;

import in.FluxGateShield.Gateway.Service.GatewayConfigurationLoader;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Pins how failures leave (or do not leave) the configuration listener. This decides what the container's
 * DefaultErrorHandler (KafkaConfig.kafkaErrorHandler) can ever see. See KAFKA_CONSUMER_RETRY_DLT.md.
 * <ul>
 *   <li>A failed refresh (Management down, timeout, 401/5xx) comes back as {@code false}. The listener returns
 *       normally: no retry, no DLT. The scheduled refresh catches up and the last good configuration stays.</li>
 *   <li>An unexpected RuntimeException that escapes the loader leaves the listener unchanged. Only that path
 *       reaches the error handler (9 retries, then gateway-configuration-events.DLT).</li>
 * </ul>
 */
class ConfigurationEventConsumerTest {

    private static final String EVENT = "{\"changeType\":\"ROUTE_UPDATED\"}";

    private GatewayConfigurationLoader loader;
    private ConfigurationEventConsumer listener;

    @BeforeEach
    void setUp() {
        loader = mock(GatewayConfigurationLoader.class);
        listener = new ConfigurationEventConsumer(loader);
    }

    @Test
    void failedRefreshReturnsNormallySoNothingReachesTheErrorHandler() {
        when(loader.refresh("kafka-event")).thenReturn(false);

        assertThatCode(() -> listener.configurationChange(EVENT)).doesNotThrowAnyException();
        verify(loader).refresh("kafka-event");
    }

    @Test
    void successfulRefreshReturnsNormally() {
        when(loader.refresh("kafka-event")).thenReturn(true);

        assertThatCode(() -> listener.configurationChange(EVENT)).doesNotThrowAnyException();
        verify(loader).refresh("kafka-event");
    }

    @Test
    void unexpectedRuntimeExceptionFromTheLoaderIsPropagatedUnchanged() {
        IllegalStateException unexpected = new IllegalStateException("unexpected");
        when(loader.refresh("kafka-event")).thenThrow(unexpected);

        assertThatThrownBy(() -> listener.configurationChange(EVENT)).isSameAs(unexpected);
        verify(loader).refresh("kafka-event");
    }
}
