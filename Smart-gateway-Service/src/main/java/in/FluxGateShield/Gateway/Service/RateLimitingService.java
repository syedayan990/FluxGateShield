package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.RateLimitResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * Fixed-window rate limiting with Redis.
 * <p>
 * Every (organization, route, caller) gets a counter that lives for 60 seconds.
 * caller = "c42" for an authenticated consumer (NEW), otherwise "ip-<client ip>".
 * Each request increments it. When the counter goes above requestsPerMinute,
 * the request is rejected with 429 until the window expires.
 * <p>
 * Why Redis + Lua? If you run 3 gateway instances, they all share ONE counter in
 * Redis. The Lua script runs atomically inside Redis, so two parallel requests can
 * never both read "99" and both get allowed.
 */
@Slf4j
@Service
public class RateLimitingService {

    private static final long WINDOW_SECONDS = 60;

    /*
     * KEYS[1] = counter key, ARGV[1] = window length in seconds.
     * Returns "currentCount:secondsLeftInWindow", e.g. "17:42".
     *
     * BUG FIXES compared to the old script:
     *   ARVG -> ARGV        (typo, Redis threw an error on every request)
     *   toString -> tostring (Lua function names are case-sensitive)
     *   TTL can be -1 if the key somehow has no expiry -> we set it again.
     */
    private static final String RATE_LIMIT_LUA = """
            local current = redis.call('INCR', KEYS[1])
            if current == 1 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
            end
            local ttl = redis.call('TTL', KEYS[1])
            if ttl < 0 then
                redis.call('EXPIRE', KEYS[1], ARGV[1])
                ttl = tonumber(ARGV[1])
            end
            return tostring(current) .. ':' .. tostring(ttl)
            """;

    private final StringRedisTemplate redisTemplate;
    private final DefaultRedisScript<String> rateLimitScript;

    public RateLimitingService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.rateLimitScript = new DefaultRedisScript<>(RATE_LIMIT_LUA, String.class);
    }

    public RateLimitResult check(GatewayRoute route, String callerIdentity) {
        Integer limitPerMinute = route.getRequestsPerMinute();
        if (limitPerMinute == null || limitPerMinute <= 0) {
            return RateLimitResult.skipped();   // no limit configured for this route
        }

        // BUG FIX: the old key had a space after "rate:"
        String key = "gateway:rate:" + route.getOrganizationId() + ":" + route.getRouteId()
                + ":" + callerIdentity.replace(':', '_');   // IPv6 addresses contain ':'

        String result;
        try {
            result = redisTemplate.execute(rateLimitScript, List.of(key), String.valueOf(WINDOW_SECONDS));
        } catch (RuntimeException exception) {
            // Redis is down. We "fail closed": better to return 503 than to let
            // unlimited traffic through to the customer's backend.
            // DIAGNOSTICS FIX: getMessage() alone was always "Unable to connect to Redis" and hid the real
            // reason (NOAUTH / WRONGPASS / connection refused / timeout); log the safe root cause too.
            log.error("Rate limiting failed for route {}: {}", route.getRouteId(), RedisFailures.describe(exception));
            throw unavailable();
        }

        if (result == null || !result.contains(":")) {
            log.error("Rate limiting failed for route {}: unexpected Redis script result", route.getRouteId());
            throw unavailable();
        }

        String[] parts = result.split(":");
        long current = Long.parseLong(parts[0]);
        long secondsLeft = Math.max(Long.parseLong(parts[1]), 1);
        long limit = limitPerMinute;

        // BUG FIX: remaining was calculated as (current - limit), which is the overflow, not what is left.
        long remaining = Math.max(limit - current, 0);

        return new RateLimitResult(current <= limit, limit, remaining, secondsLeft);
    }

    private GatewayPolicyException unavailable() {
        // BUG FIX: arguments were passed in the wrong order before.
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                GatewayOutcome.POLICY_UNAVAILABLE,
                "Rate limiting is temporarily unavailable");
    }
}
