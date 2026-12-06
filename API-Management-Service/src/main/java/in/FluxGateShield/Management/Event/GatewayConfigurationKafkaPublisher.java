package in.FluxGateShield.Management.Event;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import tools.jackson.databind.ObjectMapper;

@Slf4j
@Component
public class GatewayConfigurationKafkaPublisher {

    /// this publisher listen the localEvents and publish in the Kafka after commit
    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;

    public GatewayConfigurationKafkaPublisher(
            KafkaTemplate<String, String> kafkaTemplate,
            ObjectMapper objectMapper,
            @Value("${gateway.kafka.configuration-topic}") String topic) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
    }


    /// now we use this method for publish
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void publish(
            GatewayConfigurationChangeEvent gatewayConfigurationChangeEvent
    ) {
        String key = gatewayConfigurationChangeEvent.getOrganizationId()
                + ":" + (gatewayConfigurationChangeEvent.getRouteId() == null ?
                "organization" : gatewayConfigurationChangeEvent.getRouteId());

        try {
            kafkaTemplate.send(topic, key, objectMapper.writeValueAsString(gatewayConfigurationChangeEvent))
                    .whenComplete((result, exception) -> {
                        // BUG FIX: this callback was empty, so a failed send was never noticed.
                        // The gateway also refreshes every minute, so it will still catch up.
                        if (exception != null) {
                            log.error("Gateway configuration event {} was NOT delivered to Kafka: {}",
                                    gatewayConfigurationChangeEvent.getEventId(), exception.getMessage());
                        } else {
                            log.info("Gateway configuration event {} published ({} {})",
                                    gatewayConfigurationChangeEvent.getEventId(),
                                    gatewayConfigurationChangeEvent.getChangeType(), key);
                        }
                    });
        } catch (Exception exception) {
            log.error("Error while publishing gateway configuration change event {}",
                    gatewayConfigurationChangeEvent.getEventId(), exception);
        }
    }
}
