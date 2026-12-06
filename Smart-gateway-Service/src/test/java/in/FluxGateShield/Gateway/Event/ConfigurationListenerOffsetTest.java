package in.FluxGateShield.Gateway.Event;

import org.junit.jupiter.api.Test;
import org.springframework.kafka.annotation.KafkaListener;

import java.util.Arrays;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * AUD-5 (already implemented, locked by this test): the configuration listener must start at the LATEST offset with a
 * fresh group per instance, so a restart does not replay the topic history (the startup refresh loads the full
 * configuration anyway). The global default auto-offset-reset=earliest must not leak into this listener.
 */
class ConfigurationListenerOffsetTest {

    @Test
    void configurationListenerStartsAtLatestWithAFreshGroup() throws NoSuchMethodException {
        KafkaListener listener = ConfigurationEventConsumer.class
                .getMethod("configurationChange", String.class).getAnnotation(KafkaListener.class);

        assertTrue(Arrays.asList(listener.properties()).contains("auto.offset.reset=latest"),
                "listener must override auto.offset.reset to latest");
        assertTrue(listener.groupId().contains("${random.uuid}"), "each gateway instance needs its own group");
    }
}
