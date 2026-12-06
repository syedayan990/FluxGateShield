package in.FluxGateShield.Gateway.Model;

/**
 * Final result of one request that passed through the gateway.
 * <p>
 * Every request ends with exactly one outcome. The outcome is sent to the
 * Analytics Service, so the dashboard can show WHY a request failed
 * (rate limited? backend down? wrong method?) and not only the status code.
 */
public enum GatewayOutcome {

    // ---- request reached the backend ----
    SUCCESS,                 // backend answered 1xx/2xx/3xx
    TARGET_CLIENT_ERROR,     // backend answered 4xx
    TARGET_SERVER_ERROR,     // backend answered 5xx

    // ---- gateway stopped the request before the backend ----
    ROUTE_NOT_FOUND,         // no active route matches the path
    METHOD_NOT_ALLOWED,      // route exists but not for this HTTP method
    RATE_LIMITED,            // client sent too many requests in the window
    PAYLOAD_TOO_LARGE,       // request body is bigger than the allowed limit
    INVALID_REQUEST,         // request body could not be read

    // ---- consumer authentication + plan quota (NEW) ----
    UNAUTHORIZED,            // missing / invalid / expired API key or access token (401)
    FORBIDDEN,               // valid credentials, but not allowed for this API (403)
    QUOTA_EXCEEDED,          // consumer used up its plan (per minute / day / month) (429)

    // ---- advanced route policies (NEW) ----
    IP_BLOCKED,              // client IP not allowed by policies.ipFilter (403)
    WAF_BLOCKED,             // request looked like an attack (SQLi, XSS, ...) (403)
    CORS_PREFLIGHT,          // browser preflight (OPTIONS) answered by the gateway (204)
    CORS_REJECTED,           // preflight from a not-allowed origin (403)
    CIRCUIT_OPEN,            // every backend of the route has an open circuit breaker (503)
    BULKHEAD_FULL,           // too many requests of this route running at the same time (503)
    CACHE_HIT,               // answered from the response cache, backend not called

    // ---- idempotency ----
    IDEMPOTENT_REPLAY,       // same Idempotency-Key seen before, saved response returned
    IDEMPOTENCY_KEY_MISSING, // route needs an Idempotency-Key header but none was sent
    IDEMPOTENCY_CONFLICT,    // same key is still being processed by another request
    IDEMPOTENCY_MISMATCH,    // same key was used before with a different request body

    // ---- backend / infrastructure problems ----
    TARGET_TIMEOUT,          // backend did not answer within responseTimeoutMs
    TARGET_UNAVAILABLE,      // backend could not be reached (down / wrong URL)
    POLICY_UNAVAILABLE,      // Redis (rate limit / idempotency store) is down
    GATEWAY_ERROR;           // unexpected bug inside the gateway

    /** Converts the status code returned by the backend into an outcome. */
    public static GatewayOutcome fromTargetStatus(int statusCode) {
        if (statusCode >= 500) {
            return TARGET_SERVER_ERROR;
        }
        if (statusCode >= 400) {
            return TARGET_CLIENT_ERROR;
        }
        return SUCCESS;
    }
}
