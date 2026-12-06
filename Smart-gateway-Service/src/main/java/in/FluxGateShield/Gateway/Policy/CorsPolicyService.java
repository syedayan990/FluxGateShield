package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * NEW - policies.cors: per-route CORS, so browser apps (React, Angular ...) on another domain can call the API.
 * <p>
 * How CORS works in 2 lines: before a "non-simple" call the browser sends a PREFLIGHT
 * (OPTIONS + Origin + Access-Control-Request-Method). Only if the answer allows that origin/method
 * does the browser send the real request, and it only lets the page read responses that carry
 * Access-Control-Allow-Origin.
 * <pre>
 *   preflight, origin allowed     -> 204 + Access-Control-Allow-* headers (backend is NOT called)
 *   preflight, origin not allowed -> 403 CORS_REJECTED
 *   normal request                -> response gets Access-Control-Allow-Origin (+ Vary: Origin)
 * </pre>
 * Routes WITHOUT a cors policy are untouched (backend CORS headers pass through as before).
 */
@Service
public class CorsPolicyService {

    /** gateway headers a browser app usually wants to read */
    private static final List<String> DEFAULT_EXPOSED = List.of("X-Correlation-Id", "X-Trace-Id", "X-RateLimit-Limit",
            "X-RateLimit-Remaining", "Retry-After", "X-Quota-Remaining-Minute", "X-Quota-Remaining-Day",
            "X-Quota-Remaining-Month", "X-Cache", "Idempotent-Replayed");

    public static boolean isPreflight(HttpServletRequest request) {
        return "OPTIONS".equalsIgnoreCase(request.getMethod())
                && request.getHeader(HttpHeaders.ORIGIN) != null
                && request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD) != null;
    }

    public boolean hasPolicy(GatewayRoute route) {
        return route.policiesOrEmpty().getCors() != null;
    }

    /** Builds the answer to a preflight. Throws 403 when origin or method are not allowed. */
    public HttpHeaders preflight(GatewayRoute route, HttpServletRequest request) {
        RoutePolicies.Cors cors = route.policiesOrEmpty().getCors();
        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (!isOriginAllowed(cors, origin)) {
            throw rejected("Origin " + origin + " is not allowed to call this API");
        }
        List<String> methods = allowedMethods(route, cors);
        String requestedMethod = request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD).toUpperCase(Locale.ROOT);
        if (!methods.contains(requestedMethod)) {
            throw rejected("Method " + requestedMethod + " is not allowed by the CORS policy");
        }

        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, allowOriginValue(cors, origin));
        headers.add(HttpHeaders.VARY, "Origin");
        headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_METHODS, String.join(", ", methods));
        String requestedHeaders = request.getHeader(HttpHeaders.ACCESS_CONTROL_REQUEST_HEADERS);
        if (cors.getAllowedHeaders() != null && !cors.getAllowedHeaders().isEmpty()
                && !cors.getAllowedHeaders().contains("*")) {
            headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, String.join(", ", cors.getAllowedHeaders()));
        } else if (requestedHeaders != null) {
            headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_HEADERS, requestedHeaders);   // allow what was asked
        }
        if (cors.isAllowCredentials()) {
            headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
        }
        headers.set(HttpHeaders.ACCESS_CONTROL_MAX_AGE,
                String.valueOf(cors.getMaxAgeSeconds() == null ? 600 : cors.getMaxAgeSeconds()));
        return headers;
    }

    /** Adds CORS headers to a normal response (also to gateway errors, so the page can read them). */
    public void applyToResponse(GatewayRoute route, HttpServletRequest request, HttpHeaders headers) {
        RoutePolicies.Cors cors = route.policiesOrEmpty().getCors();
        if (cors == null) {
            return;
        }
        // the gateway owns CORS for this route: drop whatever the backend sent, to avoid duplicate headers
        List<String> backendCorsHeaders = new ArrayList<>();
        headers.forEach((name, values) -> {
            if (name.toLowerCase(Locale.ROOT).startsWith("access-control-")) {
                backendCorsHeaders.add(name);
            }
        });
        backendCorsHeaders.forEach(headers::remove);

        String origin = request.getHeader(HttpHeaders.ORIGIN);
        if (origin == null || !isOriginAllowed(cors, origin)) {
            return;   // no CORS headers -> the browser blocks the page from reading the response
        }
        headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, allowOriginValue(cors, origin));
        headers.add(HttpHeaders.VARY, "Origin");
        if (cors.isAllowCredentials()) {
            headers.set(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS, "true");
        }
        List<String> exposed = cors.getExposedHeaders() == null || cors.getExposedHeaders().isEmpty()
                ? DEFAULT_EXPOSED : cors.getExposedHeaders();
        headers.set(HttpHeaders.ACCESS_CONTROL_EXPOSE_HEADERS, String.join(", ", exposed));
    }

    // ------------------------------------------------------------------ helpers

    private static boolean isOriginAllowed(RoutePolicies.Cors cors, String origin) {
        if (origin == null || cors.getAllowedOrigins() == null) {
            return false;
        }
        return cors.getAllowedOrigins().contains("*")
                || cors.getAllowedOrigins().stream().anyMatch(allowed -> allowed.equalsIgnoreCase(origin));
    }

    /** "*" only without credentials; with credentials the exact origin must be echoed. */
    private static String allowOriginValue(RoutePolicies.Cors cors, String origin) {
        return cors.getAllowedOrigins().contains("*") && !cors.isAllowCredentials() ? "*" : origin;
    }

    private static List<String> allowedMethods(GatewayRoute route, RoutePolicies.Cors cors) {
        List<String> source = cors.getAllowedMethods() != null && !cors.getAllowedMethods().isEmpty()
                ? cors.getAllowedMethods()
                : route.getAllowedMethods() == null ? List.of() : new ArrayList<>(route.getAllowedMethods());
        return source.stream().map(method -> method.toUpperCase(Locale.ROOT)).toList();
    }

    private static GatewayPolicyException rejected(String message) {
        return new GatewayPolicyException(HttpStatus.FORBIDDEN, GatewayOutcome.CORS_REJECTED, message);
    }
}
