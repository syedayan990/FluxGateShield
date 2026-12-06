package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Exception.LoginRateLimitedException;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B9: 5 failures / username+IP / 15 min, 20 failures / IP / minute, 429 + Retry-After, bounded memory. */
class LoginAttemptLimiterTest {

    private final MutableClock clock = new MutableClock();
    private final LoginAttemptLimiter limiter = new LoginAttemptLimiter(clock, 5, 900, 20, 60);

    @Test
    void sixthAttemptAfterFiveFailuresIsBlockedWithRetryAfter() {
        for (int i = 0; i < 5; i++) {
            limiter.checkAllowed("alice", "1.2.3.4");
            limiter.recordFailure("alice", "1.2.3.4");
        }
        assertThatThrownBy(() -> limiter.checkAllowed("alice", "1.2.3.4"))
                .isInstanceOf(LoginRateLimitedException.class)
                .satisfies(e -> assertThat(((LoginRateLimitedException) e).getRetryAfterSeconds()).isEqualTo(900));
    }

    @Test
    void blockAppliesRegardlessOfPasswordAndEndsAfterWindow() {
        failTimes("alice", "1.2.3.4", 5);
        clock.advance(Duration.ofMinutes(10));
        assertThatThrownBy(() -> limiter.checkAllowed("alice", "1.2.3.4"))
                .isInstanceOf(LoginRateLimitedException.class)
                .satisfies(e -> assertThat(((LoginRateLimitedException) e).getRetryAfterSeconds()).isEqualTo(300));
        clock.advance(Duration.ofMinutes(5));
        assertThatCode(() -> limiter.checkAllowed("alice", "1.2.3.4")).doesNotThrowAnyException();
    }

    @Test
    void usernameIsCaseInsensitiveAndOtherIpOrUserIsNotAffected() {
        failTimes("Alice", "1.2.3.4", 5);
        assertThatThrownBy(() -> limiter.checkAllowed(" alice ", "1.2.3.4")).isInstanceOf(LoginRateLimitedException.class);
        assertThatCode(() -> limiter.checkAllowed("alice", "5.6.7.8")).doesNotThrowAnyException();
        assertThatCode(() -> limiter.checkAllowed("bob", "1.2.3.4")).doesNotThrowAnyException();
    }

    @Test
    void successResetsTheUsernameCounter() {
        failTimes("alice", "1.2.3.4", 4);
        limiter.recordSuccess("alice", "1.2.3.4");
        failTimes("alice", "1.2.3.4", 4);
        assertThatCode(() -> limiter.checkAllowed("alice", "1.2.3.4")).doesNotThrowAnyException();
    }

    @Test
    void sprayingManyUsernamesFromOneIpHitsThePerIpLimit() {
        for (int i = 0; i < 20; i++) {
            limiter.recordFailure("user" + i, "9.9.9.9");
        }
        assertThatThrownBy(() -> limiter.checkAllowed("fresh-user", "9.9.9.9"))
                .isInstanceOf(LoginRateLimitedException.class)
                .satisfies(e -> assertThat(((LoginRateLimitedException) e).getRetryAfterSeconds()).isEqualTo(60));
        clock.advance(Duration.ofSeconds(60));
        assertThatCode(() -> limiter.checkAllowed("fresh-user", "9.9.9.9")).doesNotThrowAnyException();
    }

    @Test
    void memoryIsBounded() {
        for (int i = 0; i < LoginAttemptLimiter.MAX_ENTRIES + 5_000; i++) {
            limiter.recordFailure("user" + i, "10.0." + (i / 250) + "." + (i % 250));
        }
        assertThat(limiter.trackedEntries()).isLessThanOrEqualTo(2 * LoginAttemptLimiter.MAX_ENTRIES);
    }

    private void failTimes(String user, String ip, int n) {
        for (int i = 0; i < n; i++) {
            limiter.recordFailure(user, ip);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant now = Instant.parse("2026-12-06T12:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
