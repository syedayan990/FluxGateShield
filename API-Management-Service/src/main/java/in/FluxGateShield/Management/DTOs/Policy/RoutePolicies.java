package in.FluxGateShield.Management.DTOs.Policy;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.ArrayList;
import java.util.List;

/**
 * NEW - all "advanced" settings of ONE route, stored as one JSON document (column api_routes.advanced_policies).
 * <p>
 * Every section is OPTIONAL. A missing section (null) = feature off = old behaviour.
 * The Smart Gateway has a class with the SAME shape (Gateway/DTOs/RoutePolicies.java).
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
public class RoutePolicies extends UnknownFieldTracker {

    /** Header-based versioning: request header X-API-Version must equal this. null = default version of the path. */
    @Pattern(regexp = "^[A-Za-z0-9._-]{1,30}$", message = "apiVersion: letters, digits, . _ - (max 30)")
    private String apiVersion;

    @Valid private Cors cors;
    @Valid private IpFilter ipFilter;
    @Valid private Waf waf;
    @Valid private Limits limits;
    @Valid private LoadBalancing loadBalancing;
    @Valid private HealthCheck healthCheck;
    @Valid private CircuitBreaker circuitBreaker;
    @Valid private Retry retry;
    @Valid private Bulkhead bulkhead;
    @Valid private Cache cache;
    @Valid private List<TransformRule> requestTransform = new ArrayList<>();
    @Valid private List<TransformRule> responseTransform = new ArrayList<>();
    @Valid private Canary canary;
    @Valid private BlueGreen blueGreen;
    @Valid private Streaming streaming;

    // ------------------------------------------------------------------ sections

    @Getter @Setter @NoArgsConstructor
    public static class Cors extends UnknownFieldTracker {
        /** exact origins, e.g. https://app.acme.com, or "*" (not allowed together with allowCredentials) */
        @NotEmpty private List<@NotBlank String> allowedOrigins = new ArrayList<>();
        /** empty = the route's allowed methods */
        private List<String> allowedMethods = new ArrayList<>();
        /** empty = whatever the browser asks for */
        private List<String> allowedHeaders = new ArrayList<>();
        private List<String> exposedHeaders = new ArrayList<>();
        private boolean allowCredentials;
        @Min(0) @Max(86400) private Integer maxAgeSeconds = 600;
    }

    @Getter @Setter @NoArgsConstructor
    public static class IpFilter extends UnknownFieldTracker {
        /** if not empty, ONLY these networks may call (CIDR, e.g. 10.0.0.0/8 or 2001:db8::/32 or a single IP) */
        private List<@NotBlank String> allow = new ArrayList<>();
        /** always blocked, checked before "allow" */
        private List<@NotBlank String> deny = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Waf extends UnknownFieldTracker {
        /** blocks typical SQL injection, XSS, path traversal and command injection patterns */
        private boolean enabled;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Limits extends UnknownFieldTracker {
        /** smaller than the gateway-wide limit (10 MB) */
        @Min(1) private Integer maxRequestBodyBytes;
    }

    @Getter @Setter @NoArgsConstructor
    public static class LoadBalancing extends UnknownFieldTracker {
        /** ROUND_ROBIN | RANDOM | WEIGHTED */
        @Pattern(regexp = "ROUND_ROBIN|RANDOM|WEIGHTED", message = "strategy: ROUND_ROBIN, RANDOM or WEIGHTED")
        private String strategy = "ROUND_ROBIN";
        /** EXTRA backends; the route's targetBaseUrl is always backend no. 1 (weight 1) */
        @Valid private List<Upstream> upstreams = new ArrayList<>();
    }

    @Getter @Setter @NoArgsConstructor
    public static class Upstream extends UnknownFieldTracker {
        @NotBlank @Size(max = 1000) private String url;
        @Min(1) @Max(100) private Integer weight = 1;
    }

    @Getter @Setter @NoArgsConstructor
    public static class HealthCheck extends UnknownFieldTracker {
        /** GET <backend><path> must answer 2xx/3xx */
        @NotBlank @Pattern(regexp = "^/.*", message = "path must start with /") private String path = "/health";
        @Min(2) @Max(3600) private Integer intervalSeconds = 10;
        /** failed checks in a row before a backend is taken out */
        @Min(1) @Max(10) private Integer unhealthyThreshold = 2;
    }

    @Getter @Setter @NoArgsConstructor
    public static class CircuitBreaker extends UnknownFieldTracker {
        private boolean enabled = true;
        /** failures in a row (timeout, connection error, 5xx) before the circuit opens */
        @Min(1) @Max(100) private Integer failureThreshold = 5;
        /** how long the backend gets no traffic before one test request is allowed */
        @Min(1) @Max(3600) private Integer openSeconds = 30;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Retry extends UnknownFieldTracker {
        /** total attempts including the first one (1 = no retry). Only for GET/HEAD/OPTIONS/PUT/DELETE. */
        @Min(1) @Max(5) private Integer maxAttempts = 2;
        @Min(0) @Max(5000) private Integer backoffMs = 100;
        private List<@Min(500) @Max(599) Integer> retryOnStatus = new ArrayList<>(List.of(502, 503, 504));
    }

    @Getter @Setter @NoArgsConstructor
    public static class Bulkhead extends UnknownFieldTracker {
        /** max requests of this route running at the same time (per gateway instance) */
        @Min(1) @Max(10000) private Integer maxConcurrentRequests;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Cache extends UnknownFieldTracker {
        /** GET responses with status 200 are kept this long in Redis */
        @Min(1) @Max(86400) private Integer ttlSeconds;
    }

    @Getter @Setter @NoArgsConstructor
    public static class TransformRule extends UnknownFieldTracker {
        /** ADD_FIELD | REMOVE_FIELD | RENAME_FIELD | REPLACE_TEXT */
        @NotBlank
        @Pattern(regexp = "ADD_FIELD|REMOVE_FIELD|RENAME_FIELD|REPLACE_TEXT",
                message = "action: ADD_FIELD, REMOVE_FIELD, RENAME_FIELD or REPLACE_TEXT")
        private String action;
        /** JSON field, dot path for nested objects: "customer.address.zip" */
        @Size(max = 200) private String field;
        /** ADD_FIELD: any JSON value (string, number, true/false, object) */
        private Object value;
        /** RENAME_FIELD: new name (same parent object) */
        @Size(max = 200) private String newName;
        /** REPLACE_TEXT: Java regular expression + replacement */
        @Size(max = 500) private String pattern;
        @Size(max = 2000) private String replacement;
    }

    @Getter @Setter @NoArgsConstructor
    public static class Canary extends UnknownFieldTracker {
        @NotBlank @Size(max = 1000) private String url;
        /** share of normal traffic sent to the canary, 0-100 */
        @Min(0) @Max(100) private Integer weightPercent = 0;
        /** optional: requests with this header = value ALWAYS go to the canary (for testers) */
        @Size(max = 100) private String headerName;
        @Size(max = 200) private String headerValue;
    }

    @Getter @Setter @NoArgsConstructor
    public static class BlueGreen extends UnknownFieldTracker {
        @NotBlank @Size(max = 1000) private String blueUrl;
        @NotBlank @Size(max = 1000) private String greenUrl;
        /** BLUE | GREEN - switching this value moves 100 % of the traffic at once */
        @NotBlank @Pattern(regexp = "BLUE|GREEN", message = "active: BLUE or GREEN") private String active = "BLUE";
    }

    @Getter @Setter @NoArgsConstructor
    public static class Streaming extends UnknownFieldTracker {
        /** stream the backend response to the client (SSE, big downloads). Disables cache, idempotency storage and response transforms. */
        private boolean enabled;
    }
}
