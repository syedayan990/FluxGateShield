package in.FluxGateShield.Gateway.Service;

import org.junit.jupiter.api.Test;
import org.springframework.data.redis.RedisConnectionFailureException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The log line must show the REAL Redis problem (root cause) but never a credential. */
class RedisFailuresTest {

    @Test
    void showsOuterExceptionAndRootCause() {
        Exception exception = new RedisConnectionFailureException("Unable to connect to Redis",
                new IllegalStateException("Unable to connect to localhost/<unresolved>:6379",
                        new RuntimeException("NOAUTH HELLO must be called with the client already authenticated")));

        String text = RedisFailures.describe(exception);

        assertEquals("RedisConnectionFailureException: Unable to connect to Redis"
                + " | root cause RuntimeException: NOAUTH HELLO must be called with the client already authenticated", text);
    }

    @Test
    void exceptionWithoutCauseIsDescribedOnce() {
        assertEquals("IllegalStateException: boom", RedisFailures.describe(new IllegalStateException("boom")));
    }

    @Test
    void masksUriUserInfoAndPasswordPairs() {
        String text = RedisFailures.describe(new IllegalStateException(
                "cannot reach redis://default:s3cr3t-value@redis:6379/15 with password=s3cr3t-value"));

        assertFalse(text.contains("s3cr3t-value"), text);
        assertTrue(text.contains("redis://***@redis:6379/15"), text);
        assertTrue(text.contains("password=***"), text);
    }

    @Test
    void longMessagesAreShortenedAndKeptOnOneLine() {
        String text = RedisFailures.safe("line1\nline2 " + "x".repeat(1000));

        assertFalse(text.contains("\n"));
        assertEquals(RedisFailures.MAX_MESSAGE_LENGTH + 3, text.length());
    }

    @Test
    void nullsAreHandled() {
        assertEquals("unknown error", RedisFailures.describe(null));
        assertEquals("IllegalStateException: (no message)", RedisFailures.describe(new IllegalStateException()));
    }
}
