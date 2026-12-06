package in.FluxGateShield.Gateway.DTOs;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Getter
@Setter
@NoArgsConstructor
public class GatewayRoute {

    private Long id;
    private Long organizationId;

    private String routeId;
    private String name;
    private String pathPattern;
    private String targetBaseUrl;
    private String targetPathPrefix;

    private Integer requestsPerMinute;
    private Integer responseTimeoutMs;

    private boolean idempotencyEnable;
    private boolean active;

    private Long configurationVersion;

    private Set<String> allowedMethods = new HashSet<>();
    private List<HeaderRule> headerRules =  new ArrayList<HeaderRule>();

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;

    // NEW: consumer authentication (see ConsumerAuthService). null / "NONE" = open route
    private String authMode = "NONE";
    private String jwtIssuer;
    private String jwtJwksUri;
    private String jwtAudience;
    private String jwtClientClaim;

    // NEW: advanced policies (CORS, IP filter, WAF, load balancing, circuit breaker, ...). null = none.
    private RoutePolicies policies;

    /** Never null - saves a null check in every policy service. */
    public RoutePolicies policiesOrEmpty() {
        return policies == null ? EMPTY_POLICIES : policies;
    }

    private static final RoutePolicies EMPTY_POLICIES = new RoutePolicies();
}
