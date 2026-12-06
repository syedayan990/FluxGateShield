package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.RateLimitResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.connection.RedisStandaloneConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceClientConfiguration;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.http.HttpStatus;

import java.net.ServerSocket;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Fixed-window rate limiting: success path, limit reached, and FAIL CLOSED (503 POLICY_UNAVAILABLE)
 * whenever Redis can not answer - with the real root cause in the log.
 */
@ExtendWith(OutputCaptureExtension.class)
class RateLimitingServiceTest {

    private static final String KEY = "gateway:rate:1:a3-orders:ip-127.0.0.1";

    private final StringRedisTemplate redis = mock(StringRedisTemplate.class);
    private final RateLimitingService service = new RateLimitingService(redis);

    @Test
    void allowsRequestAndReportsRemainingWhenRedisAnswers() {
        redisAnswers("1:60");

        RateLimitResult result = service.check(route(120), "ip-127.0.0.1");

        assertTrue(result.isAllowed());
        assertEquals(120, result.getLimit());
        assertEquals(119, result.getRemaining());
        assertEquals(60, result.getRetryAfterSeconds());
    }

    @Test
    void blocksWhenCounterIsAboveLimit() {
        redisAnswers("121:17");

        RateLimitResult result = service.check(route(120), "ip-127.0.0.1");

        assertFalse(result.isAllowed());
        assertEquals(0, result.getRemaining());
        assertEquals(17, result.getRetryAfterSeconds());
    }

    @Test
    void routeWithoutLimitDoesNotTouchRedis() {
        assertTrue(service.check(route(null), "ip-127.0.0.1").isAllowed());
        verifyNoInteractions(redis);
    }

    @Test
    void redisFailureFailsClosedAndLogsRootCause(CapturedOutput output) {
        when(redis.execute(any(RedisScript.class), eq(List.of(KEY)), eq("60")))
                .thenThrow(new RedisConnectionFailureException("Unable to connect to Redis",
                        new IllegalStateException("WRONGPASS invalid username-password pair or user is disabled.")));

        GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                () -> service.check(route(120), "ip-127.0.0.1"));

        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatus());
        assertEquals(GatewayOutcome.POLICY_UNAVAILABLE, exception.getOutcome());
        assertEquals("Rate limiting is temporarily unavailable", exception.getMessage());
        assertTrue(output.getAll().contains("Rate limiting failed for route a3-orders: RedisConnectionFailureException:"
                + " Unable to connect to Redis | root cause IllegalStateException: WRONGPASS"), output.getAll());
    }

    @Test
    void unexpectedScriptResultFailsClosed() {
        redisAnswers(null);

        GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                () -> service.check(route(120), "ip-127.0.0.1"));

        assertEquals(GatewayOutcome.POLICY_UNAVAILABLE, exception.getOutcome());
    }

    /** Real Lettuce client against a port where nothing listens = Redis genuinely unavailable. */
    @Test
    void unreachableRedisWithRealClientFailsClosed(CapturedOutput output) throws Exception {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0)) {
            closedPort = socket.getLocalPort();
        }
        LettuceConnectionFactory factory = new LettuceConnectionFactory(
                new RedisStandaloneConfiguration("127.0.0.1", closedPort),
                LettuceClientConfiguration.builder().commandTimeout(Duration.ofSeconds(2)).build());
        factory.afterPropertiesSet();
        factory.start();
        try {
            RateLimitingService real = new RateLimitingService(new StringRedisTemplate(factory));

            GatewayPolicyException exception = assertThrows(GatewayPolicyException.class,
                    () -> real.check(route(120), "ip-127.0.0.1"));

            assertEquals(HttpStatus.SERVICE_UNAVAILABLE, exception.getStatus());
            assertEquals(GatewayOutcome.POLICY_UNAVAILABLE, exception.getOutcome());
            assertTrue(output.getAll().contains("Rate limiting failed for route a3-orders:"
                    + " RedisConnectionFailureException: Unable to connect to Redis | root cause "), output.getAll());
        } finally {
            factory.destroy();
        }
    }

    @SuppressWarnings("unchecked")
    private void redisAnswers(String scriptResult) {
        when(redis.execute(any(RedisScript.class), eq(List.of(KEY)), eq("60"))).thenReturn(scriptResult);
    }

    static GatewayRoute route(Integer requestsPerMinute) {
        GatewayRoute route = new GatewayRoute();
        route.setOrganizationId(1L);
        route.setRouteId("a3-orders");
        route.setRequestsPerMinute(requestsPerMinute);
        return route;
    }
}
