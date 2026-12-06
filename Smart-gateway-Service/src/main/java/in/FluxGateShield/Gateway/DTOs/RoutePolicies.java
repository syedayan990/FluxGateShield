package in.FluxGateShield.Gateway.DTOs;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * NEW - advanced settings of ONE route, received from API Management (field "policies" of a route).
 * <p>
 * Every section is OPTIONAL. A missing section (null) = feature off = old behaviour.
 * SAME shape as API-Management-Service/DTOs/Policy/RoutePolicies.java (validation happens there).
 * <pre>
 * {
 *   "apiVersion": "v2",
 *   "cors":           { "allowedOrigins": ["https://app.acme.com"], "allowCredentials": false, "maxAgeSeconds": 600 },
 *   "ipFilter":       { "allow": ["10.0.0.0/8"], "deny": ["203.0.113.7/32"] },
 *   "waf":            { "enabled": true },
 *   "limits":         { "maxRequestBodyBytes": 1048576 },
 *   "loadBalancing":  { "strategy": "ROUND_ROBIN", "upstreams": [ { "url": "http://orders-2:9000", "weight": 1 } ] },
 *   "healthCheck":    { "path": "/health", "intervalSeconds": 10 },
 *   "circuitBreaker": { "enabled": true, "failureThreshold": 5, "openSeconds": 30 },
 *   "retry":          { "maxAttempts": 2, "backoffMs": 100, "retryOnStatus": [502, 503, 504] },
 *   "bulkhead":       { "maxConcurrentRequests": 50 },
 *   "cache":          { "ttlSeconds": 30 },
 *   "requestTransform":  [ { "action": "ADD_FIELD", "field": "source", "value": "gateway" } ],
 *   "responseTransform": [ { "action": "REMOVE_FIELD", "field": "internal.debug" } ],
 *   "canary":         { "url": "http://orders-v2:9000", "weightPercent": 10, "headerName": "X-Canary", "headerValue": "true" },
 *   "blueGreen":      { "blueUrl": "http://orders-blue:9000", "greenUrl": "http://orders-green:9000", "active": "BLUE" },
 *   "streaming":      { "enabled": true }
 * }
 * </pre>
 */
@Getter
@Setter
@NoArgsConstructor
public class RoutePolicies {

    /** Header-based versioning: request header X-API-Version must equal this. null = default version of the path. */
    private String apiVersion;

    private Cors cors;
    private IpFilter ipFilter;
    private Waf waf;
    private Limits limits;
    private LoadBalancing loadBalancing;
    private HealthCheck healthCheck;
    private CircuitBreaker circuitBreaker;
    private Retry retry;
    private Bulkhead bulkhead;
    private Cache cache;
    private List<TransformRule> requestTransform = new ArrayList<>();
    private List<TransformRule> responseTransform = new ArrayList<>();
    private Canary canary;
    private BlueGreen blueGreen;
    private Streaming streaming;

    // ------------------------------------------------------------------ sections

    @Getter @Setter @NoArgsConstructor
    public static class Cors {
        /** exact origins, e.g. https://app.acme.com, or "*" (not allowed together with allowCredentials) */
        private List<String> allowedOrigins = new ArrayList<>();
        /** empty = the route's allowed methods */
        private List<String> allowedMethods = new ArrayList<>();
        /** empty = whatever the browser asks for */
        private List<String> allowedHeaders = new ArrayList<>();
        private List<String> exposedHeaders = new ArrayList<>();
        private boolean allowCredentials;
        private Integer maxAgeSeconds = 600;
    }

    @Getter @Setter @NoArgsConstructor
    public static class IpFilter {
        /** if not empty, ONLY these networks may call (CIDR, e.g. 10.0.0.0/8 or 2001:db8::/32 or a single IP) */
        private List<String> allow = new ArrayList<>();
        /** always blocked, checked before "allow" */
        private List<String> deny = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Waf {
        /** blocks typical SQL injection, XSS, path traversal and command injection patterns */
        private boolean enabled;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Limits {
        /** smaller than the gateway-wide limit (10 MB) */
        private Integer maxRequestBodyBytes;
    }

    @Getter @Setter @NoArgsConstructor
    public static class LoadBalancing {
        /** ROUND_ROBIN | RANDOM | WEIGHTED */
        private String strategy = "ROUND_ROBIN";
        /** EXTRA backends; the route's targetBaseUrl is always backend no. 1 (weight 1) */
        private List<Upstream> upstreams = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Upstream {
        private String url;
        private Integer weight = 1;
    }

    @Getter @Setter @NoArgsConstructor
    public static class HealthCheck {
        /** GET <backend><path> must answer 2xx/3xx */
        private String path = "/health";
        private Integer intervalSeconds = 10;
        /** failed checks in a row before a backend is taken out */
        private Integer unhealthyThreshold = 2;
    }

    @Getter @Setter @NoArgsConstructor
    public static class CircuitBreaker {
        private boolean enabled = true;
        /** failures in a row (timeout, connection error, 5xx) before the circuit opens */
        private Integer failureThreshold = 5;
        /** how long the backend gets no traffic before one test request is allowed */
        private Integer openSeconds = 30;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Retry {
        /** total attempts including the first one (1 = no retry). Only for GET/HEAD/OPTIONS/PUT/DELETE. */
        private Integer maxAttempts = 2;
        private Integer backoffMs = 100;
        private List<Integer> retryOnStatus = new ArrayList<>(List.of(502, 503, 504));
    }

    @Getter @Setter @NoArgsConstructor
    public static class Bulkhead {
        /** max requests of this route running at the same time (per gateway instance) */
        private Integer maxConcurrentRequests;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Cache {
        /** GET responses with status 200 are kept this long in Redis */
        private Integer ttlSeconds;
    }

    @Getter @Setter @NoArgsConstructor
    public static class TransformRule {
        /** ADD_FIELD | REMOVE_FIELD | RENAME_FIELD | REPLACE_TEXT */
        private String action;
        /** JSON field, dot path for nested objects: "customer.address.zip" */
        private String field;
        /** ADD_FIELD: any JSON value (string, number, true/false, object) */
        private Object value;
        /** RENAME_FIELD: new name (same parent object) */
        private String newName;
        /** REPLACE_TEXT: Java regular expression + replacement */
        private String pattern;
        private String replacement;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Canary {
        private String url;
        /** share of normal traffic sent to the canary, 0-100 */
        private Integer weightPercent = 0;
        /** optional: requests with this header = value ALWAYS go to the canary (for testers) */
        private String headerName;
        private String headerValue;
    }

    @Getter @Setter @NoArgsConstructor
    public static class BlueGreen {
        private String blueUrl;
        private String greenUrl;
        /** BLUE | GREEN - switching this value moves 100 % of the traffic at once */
        private String active = "BLUE";
    }

    @Getter @Setter @NoArgsConstructor
    public static class Streaming {
        /** stream the backend response to the client (SSE, big downloads). Disables cache, idempotency storage and response transforms. */
        private boolean enabled;
    }
}
