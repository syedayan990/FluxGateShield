package in.FluxGateShield.Gateway.DTOs;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * One consumer as returned by Management: GET /api/gateway/consumers
 * (field names must match GatewayConsumerResponse in API-Management-Service).
 */
@Getter
@Setter
@NoArgsConstructor
public class GatewayConsumer {
    private Long consumerId;
    private Long organizationId;
    private String name;
    private String jwtClientId;
    private String planName;
    private Integer requestsPerMinute;   // null = no limit
    private Integer requestsPerDay;
    private Integer requestsPerMonth;
    private List<ApiKey> apiKeys = new ArrayList<>();

    @Getter
    @Setter
    @NoArgsConstructor
    public static class ApiKey {
        private String keyHash;           // SHA-256 hex of the real key
        private Long expiresAtEpochMs;    // null = never expires
    }
}
