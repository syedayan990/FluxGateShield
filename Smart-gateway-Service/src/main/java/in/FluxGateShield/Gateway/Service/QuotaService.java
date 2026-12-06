package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.AuthenticatedConsumer;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.QuotaResult;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;

/**
 * Per-consumer quotas from the consumer's PLAN (minute / day / month), shared by all gateway instances via Redis.
 * <p>
 * Different from RateLimitingService:
 * <ul>
 *   <li>RateLimitingService = per ROUTE, protects one backend ("orders API max 100/min per caller")</li>
 *   <li>QuotaService        = per CONSUMER, over ALL routes of the organization ("FREE plan: 1 000/day")</li>
 * </ul>
 * Windows are calendar windows in UTC: the day counter resets at 00:00 UTC, the month counter on the 1st.
 * <p>
 * The Lua script first checks ALL windows and only then increments them, atomically. So a request blocked
 * by the daily limit does not eat from the monthly quota.
 */
@Slf4j
@Service
public class QuotaService {

    /*
     * KEYS[1..3] = minute, day, month counter
     * ARGV[1..3] = limits (0 = no limit),  ARGV[4..6] = TTL seconds of the counters
     * returns {0, windowIndex, currentCount}  when blocked
     *         {1, countMinute, countDay, countMonth} when allowed (0 for windows without limit)
     */
    private static final String QUOTA_LUA = """
            for i = 1, 3 do
                local limit = tonumber(ARGV[i])
                if limit > 0 then
                    local current = tonumber(redis.call('GET', KEYS[i]) or '0')
                    if current >= limit then
                        return {0, i, current}
                    end
                end
            end
            local result = {1}
            for i = 1, 3 do
                local limit = tonumber(ARGV[i])
                if limit > 0 then
                    local current = redis.call('INCR', KEYS[i])
                    if current == 1 then
                        redis.call('EXPIRE', KEYS[i], ARGV[i + 3])
                    end
                    result[#result + 1] = current
                else
                    result[#result + 1] = 0
                end
            end
            return result
            """;

    private static final String[] WINDOW_NAMES = {"minute", "day", "month"};

    private final StringRedisTemplate redisTemplate;
    @SuppressWarnings("rawtypes")
    private final DefaultRedisScript<List> quotaScript;
    private final Clock clock;

    public QuotaService(StringRedisTemplate redisTemplate) {
        this.redisTemplate = redisTemplate;
        this.quotaScript = new DefaultRedisScript<>(QUOTA_LUA, List.class);
        this.clock = Clock.systemUTC();
    }

    public QuotaResult check(AuthenticatedConsumer consumer) {
        if (consumer == null || !consumer.hasQuota()) {
            return QuotaResult.unlimited(consumer == null ? null : consumer.planName());
        }
        long minuteLimit = limit(consumer.requestsPerMinute());
        long dayLimit = limit(consumer.requestsPerDay());
        long monthLimit = limit(consumer.requestsPerMonth());

        Instant now = clock.instant();
        ZonedDateTime utc = now.atZone(ZoneOffset.UTC);
        LocalDate today = utc.toLocalDate();
        YearMonth month = YearMonth.from(utc);

        // {c<id>} is a Redis Cluster "hash tag": all 3 keys land on the same node, so the Lua script works there too
        String base = "gateway:quota:{c" + consumer.consumerId() + "}:";
        List<String> keys = List.of(
                base + "m:" + now.getEpochSecond() / 60,
                base + "d:" + today,
                base + "M:" + month);

        List<?> raw;
        try {
            raw = redisTemplate.execute(quotaScript, keys,
                    String.valueOf(minuteLimit), String.valueOf(dayLimit), String.valueOf(monthLimit),
                    "120", String.valueOf(Duration.ofDays(2).toSeconds()), String.valueOf(Duration.ofDays(32).toSeconds()));
        } catch (RuntimeException exception) {
            // same policy as the rate limiter: Redis down -> fail closed (503), never unlimited traffic
            log.error("Quota check failed for consumer {}: {}", consumer.consumerId(), exception.getMessage());
            throw unavailable();
        }
        if (raw == null || raw.isEmpty()) {
            throw unavailable();
        }

        long[] limits = {minuteLimit, dayLimit, monthLimit};
        if (number(raw.get(0)) == 0) {
            int window = (int) number(raw.get(1)) - 1;      // Lua index 1..3 -> 0..2
            long retryAfter = secondsUntilReset(window, utc);
            return new QuotaResult(false, consumer.planName(), WINDOW_NAMES[window], limits[window], retryAfter,
                    minuteLimit, window == 0 ? 0 : -1, dayLimit, window == 1 ? 0 : -1, monthLimit, window == 2 ? 0 : -1);
        }
        long usedMinute = number(raw.get(1));
        long usedDay = number(raw.get(2));
        long usedMonth = number(raw.get(3));
        return new QuotaResult(true, consumer.planName(), null, 0, 0,
                minuteLimit, remaining(minuteLimit, usedMinute),
                dayLimit, remaining(dayLimit, usedDay),
                monthLimit, remaining(monthLimit, usedMonth));
    }

    /** Seconds until the blocked window starts again (used for the Retry-After header). */
    static long secondsUntilReset(int window, ZonedDateTime utc) {
        ZonedDateTime reset = switch (window) {
            case 0 -> utc.withSecond(0).withNano(0).plusMinutes(1);
            case 1 -> utc.toLocalDate().plusDays(1).atStartOfDay(ZoneOffset.UTC);
            default -> YearMonth.from(utc).plusMonths(1).atDay(1).atStartOfDay(ZoneOffset.UTC);
        };
        return Math.max(Duration.between(utc, reset).toSeconds(), 1);
    }

    private static long limit(Integer value) {
        return value == null || value <= 0 ? 0 : value;
    }

    private static long remaining(long limit, long used) {
        return limit <= 0 ? -1 : Math.max(limit - used, 0);
    }

    private static long number(Object value) {
        return value instanceof Number n ? n.longValue() : Long.parseLong(String.valueOf(value));
    }

    private static GatewayPolicyException unavailable() {
        return new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, GatewayOutcome.POLICY_UNAVAILABLE,
                "Quota check is temporarily unavailable");
    }
}
