package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.RateLimitResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;

import java.time.Duration;
import java.util.UUID;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * OPT-IN test against a REAL Redis (skipped unless FGS_IT_REDIS=true). Runs the real Lua script.
 * <pre>
 *   FGS_IT_REDIS=true
 *   FGS_IT_REDIS_HOST      (default 127.0.0.1)
 *   FGS_IT_REDIS_PORT      (default 6379)
 *   FGS_IT_REDIS_DATABASE  (default 15 - the isolated test database)
 *   FGS_IT_REDIS_PASSWORD  (the password the running Redis accepts; never printed)
 * </pre>
 * Every test uses a random routeId, so its key never collides with real traffic; the key is deleted afterwards.
 */
@EnabledIfEnvironmentVariable(named = "FGS_IT_REDIS", matches = "true")
@ExtendWith(OutputCaptureExtension.class)
class RateLimitingServiceRedisIntegrationTest {

    private static final String HOST = env("FGS_IT_REDIS_HOST", "127.0.0.1");
    private static final int PORT = Integer.parseInt(env("FGS_IT_REDIS_PORT", "6379"));
    private static final int DATABASE = Integer.parseInt(env("FGS_IT_REDIS_DATABASE", "15"));
    private static final String PASSWORD = env("FGS_IT_REDIS_PASSWORD", "");

    @Test
    void correctPasswordAllowsRateLimitingAndBlocksAboveLimit(CapturedOutput output) {
        GatewayRoute route = route(2);
        withRedis(PASSWORD, redis -> {
            String key = "gateway:rate:999999:" + route.getRouteId() + ":ip-127.0.0.1";
            try {
                RateLimitingService service = new RateLimitingService(redis);

                RateLimitResult first = service.check(route, "ip-127.0.0.1");
                RateLimitResult second = service.check(route, "ip-127.0.0.1");
                RateLimitResult third = service.check(route, "ip-127.0.0.1");

                assertTrue(first.isAllowed());
                assertEquals(1, first.getRemaining());
                assertTrue(second.isAllowed());
                assertEquals(0, second.getRemaining());
                assertFalse(third.isAllowed());
                assertTrue(third.getRetryAfterSeconds() >= 1 && third.getRetryAfterSeconds() <= 60);
                Long ttl = redis.getExpire(key);
                assertTrue(ttl != null && ttl > 0 && ttl <= 60, "counter key must expire within the window");
            } finally {
                redis.delete(key);
            }
        });
        assertNoSecretIn(output);
    }

    @Test
    void wrongPasswordFailsClosedAndLogsWrongpass(CapturedOutput output) {
        assumeTrue(!PASSWORD.isEmpty(), "Redis without password: WRONGPASS case not applicable");
        withRedis("wrong-" + UUID.randomUUID(), redis -> {
            GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                    () -> new RateLimitingService(redis).check(route(120), "ip-127.0.0.1"));
            assertEquals(GatewayOutcome.POLICY_UNAVAILABLE, exception.getOutcome());
        });
        assertTrue(output.getAll().contains("root cause RedisCommandExecutionException: WRONGPASS"), "WRONGPASS must be logged");
        assertNoSecretIn(output);
    }

    @Test
    void missingPasswordFailsClosedAndLogsNoauth(CapturedOutput output) {
        assumeTrue(!PASSWORD.isEmpty(), "Redis without password: NOAUTH case not applicable");
        withRedis("", redis -> {
            GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                    () -> new RateLimitingService(redis).check(route(120), "ip-127.0.0.1"));
            assertEquals(GatewayOutcome.POLICY_UNAVAILABLE, exception.getOutcome());
        });
        assertTrue(output.getAll().contains("root cause RedisCommandExecutionException: NOAUTH"), "NOAUTH must be logged");
        assertNoSecretIn(output);
    }

    private static void withRedis(String password, Consumer<StringRedisTemplate> test) {
        RedisStandaloneConfiguration configuration = new RedisStandaloneConfiguration(HOST, PORT);
        configuration.setDatabase(DATABASE);
        if (!password.isEmpty()) {
            configuration.setPassword(password);
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(configuration,
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2)).build());
        factory.afterPropertiesSet();
        factory.start();
        try {
            test.accept(new StringRedisTemplate(factory));
        } finally {
            factory.destroy();
        }
    }

    private static void assertNoSecretIn(CapturedOutput output) {
        if (!PASSWORD.isEmpty()) {
            assertFalse(output.getAll().contains(PASSWORD), "the Redis password must never appear in the log");
        }
    }

    private static GatewayRoute route(int requestsPerMinute) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(999999L);
        route.setRouteId("it-rl-" + UUID.randomUUID());
        route.setRequestsPerMinute(requestsPerMinute);
        return route;
    }

    private static String env(String name, String fallback) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? fallback : value;
    }
}
