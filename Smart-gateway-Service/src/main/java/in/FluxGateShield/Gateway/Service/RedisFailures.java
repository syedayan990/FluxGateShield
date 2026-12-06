package in.FluxGateShield.Gateway.Service;

import java.util.regex.Pattern;

/**
 * Turns a Redis exception into ONE safe log line: the outer exception plus its ROOT cause.
 * <p>
 * Why: Spring Data Redis wraps every connection-time problem in
 * {@code RedisConnectionFailureException: Unable to connect to Redis}. The real reason
 * (NOAUTH = no password sent, WRONGPASS = wrong password, connection refused, unknown host, timeout)
 * is only in the cause chain, so logging {@code exception.getMessage()} alone hides it.
 * <pre>
 *   RedisConnectionFailureException: Unable to connect to Redis
 *     | root cause RedisCommandExecutionException: WRONGPASS invalid username-password pair ...
 * </pre>
 * Safety: Redis / Lettuce error texts never contain the password, but a message could contain a
 * redis:// URI with user info or a "password=..." pair, so those are masked; the text is also shortened.
 */
public final class RedisFailures {

    static final int MAX_MESSAGE_LENGTH = 300;

    private static final Pattern URI_USER_INFO = Pattern.compile("(?i)(rediss?://)[^@\\s/]*@");
    private static final Pattern SECRET_PAIR = Pattern.compile("(?i)((?:password|passwd|pwd|secret|token)\\s*[=:]\\s*)[^\\s,;&]+");

    private RedisFailures() {
    }

    public static String describe(Throwable exception) {
        if (exception == null) {
            return "unknown error";
        }
        Throwable root = exception;
        int depth = 0;
        while (root.getCause() != null && root.getCause() != root && depth++ < 20) {
            root = root.getCause();
        }
        String outer = exception.getClass().getSimpleName() + ": " + safe(exception.getMessage());
        if (root == exception) {
            return outer;
        }
        return outer + " | root cause " + root.getClass().getSimpleName() + ": " + safe(root.getMessage());
    }

    static String safe(String message) {
        if (message == null) {
            return "(no message)";
        }
        String result = URI_USER_INFO.matcher(message).replaceAll("$1***@");
        result = SECRET_PAIR.matcher(result).replaceAll("$1***");
        result = result.replaceAll("[\\r\\n]+", " ");
        return result.length() > MAX_MESSAGE_LENGTH ? result.substring(0, MAX_MESSAGE_LENGTH) + "..." : result;
    }
}
