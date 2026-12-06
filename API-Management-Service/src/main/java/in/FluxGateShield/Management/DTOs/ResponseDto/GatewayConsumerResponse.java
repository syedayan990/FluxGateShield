package in.FluxGateShield.Management.DTOs.ResponseDto;

import java.util.List;

/**
 * What the Smart Gateway needs to know about one consumer (GET /api/gateway/consumers).
 * Keys are sent as SHA-256 hashes; the gateway hashes the incoming X-API-Key and compares.
 */
public record GatewayConsumerResponse(
        Long consumerId,
        Long organizationId,
        String name,
        String jwtClientId,
        String planName,
        Integer requestsPerMinute,
        Integer requestsPerDay,
        Integer requestsPerMonth,
        List<GatewayApiKey> apiKeys) {

    /** expiresAtEpochMs = null when the key never expires. */
    public record GatewayApiKey(String keyHash, Long expiresAtEpochMs) {
    }
}
