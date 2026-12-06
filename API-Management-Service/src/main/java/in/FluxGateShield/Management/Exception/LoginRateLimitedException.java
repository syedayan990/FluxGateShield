package in.FluxGateShield.Management.Exception;

import org.springframework.http.HttpStatus;

/** SECURITY FIX (B9): too many failed logins -> 429 with Retry-After (see LoginAttemptLimiter). */
public class LoginRateLimitedException extends ApiException {

    private final long retryAfterSeconds;

    public LoginRateLimitedException(long retryAfterSeconds) {
        super(HttpStatus.TOO_MANY_REQUESTS, "Too many failed login attempts, try again later");
        this.retryAfterSeconds = Math.max(1, retryAfterSeconds);
    }

    public long getRetryAfterSeconds() {
        return retryAfterSeconds;
    }
}
