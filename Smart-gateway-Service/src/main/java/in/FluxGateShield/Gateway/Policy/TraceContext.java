package in.FluxGateShield.Gateway.Policy;

import jakarta.servlet.http.HttpServletRequest;

import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Pattern;

/**
 * NEW - distributed tracing basics with the W3C "traceparent" header (the standard OpenTelemetry uses).
 * <pre>
 *   traceparent: 00-&lt;trace id, 32 hex&gt;-&lt;span id, 16 hex&gt;-01
 * </pre>
 * The gateway keeps the caller's trace id (or starts a new trace), sends a NEW span id to the backend,
 * returns X-Trace-Id to the client and puts the trace id into the traffic event (Analytics).
 * So one id follows a request client -> gateway -> backend -> logs. A full OpenTelemetry exporter
 * (Jaeger / Tempo) can be added later without changing this header flow - see IMPLEMENTATION_LOG.md.
 */
public final class TraceContext {

    public static final String TRACEPARENT = "traceparent";
    public static final String TRACE_ID_HEADER = "X-Trace-Id";

    private static final Pattern VALID = Pattern.compile("^00-([0-9a-f]{32})-([0-9a-f]{16})-[0-9a-f]{2}$");

    private TraceContext() {
    }

    /** trace id of the incoming request, or a fresh one. */
    public static String traceId(HttpServletRequest request) {
        String header = request.getHeader(TRACEPARENT);
        if (header != null) {
            var matcher = VALID.matcher(header.trim().toLowerCase());
            if (matcher.matches() && !matcher.group(1).equals("0".repeat(32))) {
                return matcher.group(1);
            }
        }
        return randomHex(16);
    }

    /** traceparent for the call to the backend: same trace, new span (the gateway's own hop). */
    public static String childTraceparent(String traceId) {
        return "00-" + traceId + "-" + randomHex(8) + "-01";
    }

    private static String randomHex(int bytes) {
        StringBuilder hex = new StringBuilder(bytes * 2);
        for (int i = 0; i < bytes; i++) {
            hex.append(String.format("%02x", ThreadLocalRandom.current().nextInt(256)));
        }
        return hex.toString();
    }
}
