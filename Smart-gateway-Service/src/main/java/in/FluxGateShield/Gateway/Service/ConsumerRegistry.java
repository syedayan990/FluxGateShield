package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayConsumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory table of all consumers, loaded from Management together with the routes.
 * <pre>
 *   byKeyHash      : sha256(X-API-Key)            -> consumer + key expiry
 *   byJwtClient    : "orgId:clientIdFromToken"     -> consumer
 * </pre>
 * Same idea as RouteRegistry: build NEW maps and swap them in one atomic step,
 * so requests never see a half-updated table.
 */
@Slf4j
@Service
public class ConsumerRegistry {

    /** A key hash matched: which consumer, and until when the key is valid. */
    public record KeyMatch(GatewayConsumer consumer, Long expiresAtEpochMs) {
        public boolean isExpired(long nowMs) {
            return expiresAtEpochMs != null && expiresAtEpochMs <= nowMs;
        }
    }

    private record Snapshot(Map<String, KeyMatch> byKeyHash, Map<String, GatewayConsumer> byJwtClient, int size) {
    }

    private final AtomicReference<Snapshot> snapshot =
            new AtomicReference<>(new Snapshot(Map.of(), Map.of(), 0));

    public void replaceAll(List<GatewayConsumer> consumers) {
        Map<String, KeyMatch> byKeyHash = new HashMap<>();
        Map<String, GatewayConsumer> byJwtClient = new HashMap<>();
        int count = 0;
        if (consumers != null) {
            for (GatewayConsumer consumer : consumers) {
                if (consumer.getConsumerId() == null || consumer.getOrganizationId() == null) {
                    continue;
                }
                count++;
                if (consumer.getApiKeys() != null) {
                    for (GatewayConsumer.ApiKey key : consumer.getApiKeys()) {
                        if (key.getKeyHash() != null) {
                            byKeyHash.put(key.getKeyHash().toLowerCase(), new KeyMatch(consumer, key.getExpiresAtEpochMs()));
                        }
                    }
                }
                if (consumer.getJwtClientId() != null && !consumer.getJwtClientId().isBlank()) {
                    byJwtClient.put(jwtKey(consumer.getOrganizationId(), consumer.getJwtClientId()), consumer);
                }
            }
        }
        snapshot.set(new Snapshot(Map.copyOf(byKeyHash), Map.copyOf(byJwtClient), count));
        log.info("Consumer registry updated: {} consumer(s), {} API key(s)", count, byKeyHash.size());
    }

    public Optional<KeyMatch> findByKeyHash(String keyHash) {
        return Optional.ofNullable(snapshot.get().byKeyHash().get(keyHash));
    }

    public Optional<GatewayConsumer> findByJwtClient(Long organizationId, String clientId) {
        return Optional.ofNullable(snapshot.get().byJwtClient().get(jwtKey(organizationId, clientId)));
    }

    public int size() {
        return snapshot.get().size();
    }

    private static String jwtKey(Long organizationId, String clientId) {
        return organizationId + ":" + clientId;
    }
}
