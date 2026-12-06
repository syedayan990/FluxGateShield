package in.FluxGateShield.Analytics.Event;

import in.FluxGateShield.Analytics.Service.TrafficIngestionService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

/**
 * Reads every message from "gateway-traffic-events" and stores it.
 * <p>
 * Error handling (see KafkaConfig.kafkaErrorHandler and KAFKA_CONSUMER_RETRY_DLT.md):
 * <ul>
 *   <li>Broken JSON / missing eventId -> {@link InvalidTrafficEventException} (not retryable):
 *       the record goes straight to gateway-traffic-events.DLT, nothing is silently dropped.</li>
 *   <li>MongoDB down -> exception is thrown, Spring Kafka retries the message
 *       (5 retries, 3 s apart); if it still fails, the record goes to the DLT.</li>
 * </ul>
 * All consumers share ONE group id, so with 3 Analytics instances every event is
 * processed by exactly one of them (load balancing) - the opposite of the gateway's
 * configuration listener, which must broadcast.
 */
@Slf4j
@Component
public class TrafficEventConsumer {

    private final TrafficIngestionService ingestionService;
    private final ObjectMapper objectMapper;

    public TrafficEventConsumer(TrafficIngestionService ingestionService, ObjectMapper objectMapper) {
        this.ingestionService = ingestionService;
        this.objectMapper = objectMapper;
    }

    @KafkaListener(topics = "${analytics.kafka.traffic-topic}",
                   groupId = "${analytics.kafka.consumer-group}")
    public void onTrafficEvent(String message) {
        TrafficEvent event;
        try {
            event = objectMapper.readValue(message, TrafficEvent.class);
        } catch (JacksonException exception) {
            log.warn("Unreadable traffic event, sending to DLT: {} ({})", message, exception.getMessage());
            throw new InvalidTrafficEventException("Unreadable traffic event: " + exception.getOriginalMessage(),
                    exception);
        }

        if (event.getEventId() == null || event.getEventId().isBlank()) {
            log.warn("Traffic event without eventId, sending to DLT: {}", message);
            throw new InvalidTrafficEventException("Traffic event without eventId");
        }

        ingestionService.ingest(event);
    }
}
