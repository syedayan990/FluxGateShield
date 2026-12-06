package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.TrafficEvent;
import in.FluxGateShield.Gateway.Model.GatewayExchange;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.time.Instant;
import java.util.UUID;

/**
 * Sends one TrafficEvent per request to Kafka, for the Analytics Service.
 * <p>
 * Golden rule: analytics must NEVER slow down or break real traffic.
 * So sending is fire-and-forget: if Kafka is down we only log a warning,
 * the client still gets its normal response.
 * (spring.kafka.producer.properties.max.block.ms keeps send() from hanging.)
 */
@Slf4j
@Service
public class TrafficEventPublisher {

    private final KafkaTemplate<String, String> kafkaTemplate;
    private final ObjectMapper objectMapper;
    private final String topic;
    private final boolean enabled;

    public TrafficEventPublisher(KafkaTemplate<String, String> kafkaTemplate,
                                 ObjectMapper objectMapper,
                                 @Value("${gateway.kafka.traffic-topic}") String topic,
                                 @Value("${gateway.analytics.enabled:true}") boolean enabled) {
        this.kafkaTemplate = kafkaTemplate;
        this.objectMapper = objectMapper;
        this.topic = topic;
        this.enabled = enabled;
    }

    public void publish(GatewayExchange exchange) {
        if (!enabled) {
            return;
        }
        try {
            GatewayRoute route = exchange.getRoute();
            TrafficEvent event = new TrafficEvent(
                    UUID.randomUUID().toString(),
                    exchange.getCorrelationId(),
                    route == null ? null : route.getOrganizationId(),
                    route == null ? null : route.getRouteId(),
                    exchange.getMethod(),
                    exchange.getPath(),
                    exchange.getStatusCode(),
                    exchange.getOutcome().name(),
                    exchange.elapsedMillis(),
                    exchange.isRateLimited(),
                    exchange.isIdempotentReplay(),
                    exchange.getClientIp(),
                    Instant.now(),
                    exchange.getConsumer() == null ? null : exchange.getConsumer().consumerId(),
                    exchange.getConsumer() == null ? null : exchange.getConsumer().name(),
                    exchange.getTraceId());

            // Kafka key = organization id -> all events of one tenant go to the same partition (ordered)
            String key = event.getOrganizationId() == null ? "unmatched" : event.getOrganizationId().toString();

            kafkaTemplate.send(topic, key, objectMapper.writeValueAsString(event))
                    .whenComplete((result, error) -> {
                        if (error != null) {
                            log.warn("Traffic event {} was not delivered: {}", event.getEventId(), error.getMessage());
                        }
                    });
        } catch (RuntimeException exception) {
            log.warn("Could not publish traffic event for {}: {}", exchange.getCorrelationId(), exception.getMessage());
        }
    }
}
