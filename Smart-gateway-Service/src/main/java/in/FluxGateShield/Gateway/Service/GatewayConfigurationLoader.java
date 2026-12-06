package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.Client.ManagementApiClient;
import in.FluxGateShield.Gateway.DTOs.GatewayConsumer;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

/**
 * Keeps the RouteRegistry in sync with the API Management Service.
 * <p>
 * Routes are refreshed in THREE situations:
 * <ol>
 *   <li>At startup (ApplicationRunner).</li>
 *   <li>Immediately when Management publishes a change on Kafka (ConfigurationEventConsumer).</li>
 *   <li>Every minute as a safety net, in case a Kafka message was missed
 *       or Management was down at startup.</li>
 * </ol>
 * If a refresh FAILS we keep the last good routes, so traffic keeps flowing
 * even while the Management Service is down. (Old code: gateway crashed at startup.)
 */
@Slf4j
@Component
public class GatewayConfigurationLoader implements ApplicationRunner {

    private final ManagementApiClient managementApiClient;
    private final RouteRegistry routeRegistry;
    private final ConsumerRegistry consumerRegistry;

    private volatile Instant lastSuccessfulRefresh;

    public GatewayConfigurationLoader(ManagementApiClient managementApiClient,
                                      RouteRegistry routeRegistry,
                                      ConsumerRegistry consumerRegistry) {
        this.managementApiClient = managementApiClient;
        this.routeRegistry = routeRegistry;
        this.consumerRegistry = consumerRegistry;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        refresh("startup");
    }

    @Scheduled(fixedDelayString = "${gateway.config.refresh-interval-ms:60000}",
               initialDelayString = "${gateway.config.refresh-interval-ms:60000}")
    public void scheduledRefresh() {
        refresh("scheduled");
    }

    /**
     * synchronized: Kafka and the scheduler could trigger at the same time;
     * we only want one refresh running.
     *
     * @return true if the routes were updated
     */
    public synchronized boolean refresh(String reason) {
        try {
            // fetch BOTH first, then swap both: routes and consumers always come from the same moment
            List<GatewayRoute> routes = managementApiClient.fetchActiveRoutes();
            List<GatewayConsumer> consumers = managementApiClient.fetchConsumers();
            routeRegistry.replaceAll(routes);
            consumerRegistry.replaceAll(consumers);
            lastSuccessfulRefresh = Instant.now();
            log.info("Gateway configuration refreshed ({}): {} route(s), {} consumer(s)",
                    reason, routeRegistry.size(), consumerRegistry.size());
            return true;
        } catch (RuntimeException exception) {
            log.warn("Gateway configuration refresh ({}) failed, keeping {} existing route(s): {}",
                    reason, routeRegistry.size(), exception.getMessage());
            return false;
        }
    }

    public Instant getLastSuccessfulRefresh() {
        return lastSuccessfulRefresh;
    }
}
