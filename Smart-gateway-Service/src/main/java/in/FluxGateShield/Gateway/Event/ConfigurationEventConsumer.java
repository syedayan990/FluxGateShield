package in.FluxGateShield.Gateway.Event;

import in.FluxGateShield.Gateway.Service.GatewayConfigurationLoader;
import lombok.extern.slf4j.Slf4j;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Listens to "gateway-configuration-events".
 * <p>
 * Jese hi Management Service mein koi route create / update / delete hota hai,
 * wo Kafka par ek event bhejta hai. Ye method turant call hota hai aur gateway
 * nayi routes Management se dobara load kar leta hai (no restart needed).
 * <p>
 * The event is only a "something changed" signal; we always reload the full,
 * current list instead of trusting the event content. Simple and always correct.
 * <p>
 * Why a random group id per instance? Kafka gives each message to only ONE consumer
 * of a group. If you run 3 gateways in one group, only 1 of them would refresh.
 * A unique group per instance = every gateway receives every change (broadcast).
 * "latest" = don't replay old events at startup; startup loads the full config anyway.
 */
@Slf4j
@Component
public class ConfigurationEventConsumer {

    private final GatewayConfigurationLoader gatewayConfigurationLoader;

    public ConfigurationEventConsumer(GatewayConfigurationLoader gatewayConfigurationLoader) {
        this.gatewayConfigurationLoader = gatewayConfigurationLoader;
    }

    @KafkaListener(topics = "${gateway.kafka.configuration-topic}",
                   groupId = "${gateway.kafka.configuration-group}-${random.uuid}",
                   properties = "auto.offset.reset=latest")
    public void configurationChange(String event) {
        log.info("Gateway configuration change received: {}", event);
        // refresh() never throws; if Management is down the scheduled refresh will catch up
        gatewayConfigurationLoader.refresh("kafka-event");
    }
}
