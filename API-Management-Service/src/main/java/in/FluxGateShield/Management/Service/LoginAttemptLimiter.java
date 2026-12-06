package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Exception.LoginRateLimitedException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * SECURITY FIX (B9): brute-force protection for POST /api/auth/login (before: unlimited attempts).
 * <ul>
 *   <li>max 5 FAILED logins per username + client IP per 15 minutes</li>
 *   <li>max 20 FAILED logins per client IP per minute (password spraying over many usernames)</li>
 *   <li>when a limit is reached every attempt - even with the correct password - gets 429 + Retry-After
 *       until that window ends; a successful login resets the username + IP counter</li>
 * </ul>
 * Unknown usernames count exactly like wrong passwords (the 401 message stays the same, no user enumeration).
 * In memory on purpose: API-Management runs as ONE instance and has no Redis. Memory is bounded: each map keeps
 * at most {@value #MAX_ENTRIES} entries (least recently used are dropped) and windows expire by time.
 * Client IP = the direct TCP peer (request.getRemoteAddr()); Management does not trust X-Forwarded-For.
 */
@Component
public class LoginAttemptLimiter {

    static final int MAX_ENTRIES = 10_000;

    private final Clock clock;
    private final int maxFailuresPerUser;
    private final long userWindowMillis;
    private final int maxFailuresPerIp;
    private final long ipWindowMillis;
    private final Map<String, Window> userCounters = lru();
    private final Map<String, Window> ipCounters = lru();

    @Autowired
    public LoginAttemptLimiter(@Value("${fluxgateshield.login.max-failures-per-user:5}") int maxFailuresPerUser,
                               @Value("${fluxgateshield.login.user-window-seconds:900}") long userWindowSeconds,
                               @Value("${fluxgateshield.login.max-failures-per-ip:20}") int maxFailuresPerIp,
                               @Value("${fluxgateshield.login.ip-window-seconds:60}") long ipWindowSeconds) {
        this(Clock.systemUTC(), maxFailuresPerUser, userWindowSeconds, maxFailuresPerIp, ipWindowSeconds);
    }

    LoginAttemptLimiter(Clock clock, int maxFailuresPerUser, long userWindowSeconds, int maxFailuresPerIp, long ipWindowSeconds) {
        this.clock = clock;
        this.maxFailuresPerUser = maxFailuresPerUser;
        this.userWindowMillis = userWindowSeconds * 1000;
        this.maxFailuresPerIp = maxFailuresPerIp;
        this.ipWindowMillis = ipWindowSeconds * 1000;
    }

    /** @throws LoginRateLimitedException (429) while the username+IP or the IP limit is exhausted. */
    public synchronized void checkAllowed(String username, String clientIp) {
        long now = clock.millis();
        long waitMillis = Math.max(
                blockedFor(userCounters.get(userKey(username, clientIp)), maxFailuresPerUser, userWindowMillis, now),
                blockedFor(ipCounters.get(ipKey(clientIp)), maxFailuresPerIp, ipWindowMillis, now));
        if (waitMillis > 0) {
            throw new LoginRateLimitedException((waitMillis + 999) / 1000);
        }
    }

    public synchronized void recordFailure(String username, String clientIp) {
        long now = clock.millis();
        increment(userCounters, userKey(username, clientIp), userWindowMillis, now);
        increment(ipCounters, ipKey(clientIp), ipWindowMillis, now);
    }

    public synchronized void recordSuccess(String username, String clientIp) {
        userCounters.remove(userKey(username, clientIp));
    }

    synchronized int trackedEntries() {
        return userCounters.size() + ipCounters.size();
    }

    // ------------------------------------------------------------------ internals

    private static long blockedFor(Window window, int max, long windowMillis, long now) {
        if (window == null || now - window.start >= windowMillis || window.count < max) {
            return 0;
        }
        return windowMillis - (now - window.start);
    }

    private static void increment(Map<String, Window> counters, String key, long windowMillis, long now) {
        Window window = counters.get(key);
        if (window == null || now - window.start >= windowMillis) {
            window = new Window(now);
            counters.put(key, window);
        }
        window.count++;
    }

    private static String userKey(String username, String clientIp) {
        return (username == null ? "" : username.trim().toLowerCase(Locale.ROOT)) + "|" + ipKey(clientIp);
    }

    private static String ipKey(String clientIp) {
        return clientIp == null || clientIp.isBlank() ? "unknown" : clientIp;
    }

    private static Map<String, Window> lru() {
        return new LinkedHashMap<>(256, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Window> eldest) {
                return size() > MAX_ENTRIES;
            }
        };
    }

    private static final class Window {
        private final long start;
        private int count;

        private Window(long start) {
            this.start = start;
        }
    }
}
