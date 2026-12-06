package in.FluxGateShield.Gateway.Model;

/**
 * The caller of a request after the gateway has checked its API key or JWT.
 * Its id is used for the rate limit bucket, the idempotency scope and the plan quota.
 *
 * @param authMethod "API_KEY" or "JWT"
 */
public record AuthenticatedConsumer(
        Long consumerId,
        Long organizationId,
        String name,
        String planName,
        Integer requestsPerMinute,
        Integer requestsPerDay,
        Integer requestsPerMonth,
        String authMethod) {

    public boolean hasQuota() {
        return positive(requestsPerMinute) || positive(requestsPerDay) || positive(requestsPerMonth);
    }

    private static boolean positive(Integer value) {
        return value != null && value > 0;
    }
}
