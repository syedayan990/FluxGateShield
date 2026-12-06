package in.FluxGateShield.Management.Entity;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Entity
@Table(name = "api_routes")
@Getter
@Setter
@NoArgsConstructor
public class ApiRoutes {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "organization_id", nullable = false)
    private Organization organization;

    @Column(name = "routes_id")
    private String routeId;

    private String name;

    private String pathPattern;

    @Column(name = "target_base_url")
    private String targetBasedUrl;

    private String targetPathPrefix;

    @Column(name = "requests_per_minutes")
    private Integer requestPerMinute;

    private Integer responseTimeoutMs;

    private boolean idempotencyEnable;

    private boolean active;

    private Long configurationVersion;

    /// NEW (V4): how the gateway identifies the caller of this route
    @Enumerated(EnumType.STRING)
    @Column(name = "auth_mode", nullable = false)
    private RouteAuthMode authMode = RouteAuthMode.NONE;

    /// NEW (V4): only for JWT / API_KEY_OR_JWT - the tenant's OAuth server
    private String jwtIssuer;          // must equal the "iss" claim
    private String jwtJwksUri;         // public keys of the OAuth server
    private String jwtAudience;        // optional, must be in the "aud" claim
    private String jwtClientClaim;     // claim with the client id, e.g. azp / client_id / cid

    /// NEW (V5): all advanced policies (CORS, IP filter, WAF, load balancing, circuit breaker, retry,
    /// bulkhead, cache, transforms, canary, blue-green, streaming, API version) as ONE JSON column.
    /// null = none of them = old behaviour.
    @Convert(converter = RoutePoliciesConverter.class)
    @Column(name = "advanced_policies", columnDefinition = "LONGTEXT")
    private RoutePolicies advancedPolicies;

    private LocalDateTime createdAt;

    private LocalDateTime updatedAt;

    /// route_allowed_method does not exist independently so mapped this with api_routes
    @ElementCollection(fetch = FetchType.EAGER)
    @CollectionTable(
            name = "routes_allowed_methods",
            joinColumns = @JoinColumn(name = "route_pk")
    )
    @Column(name = "http_method")
    private Set<String> allowedMethods = new HashSet<>();

    @OneToMany(
            mappedBy = "routes",
            cascade = CascadeType.ALL,
            orphanRemoval = true
    )
    private List<RouteHeaderRule> headerRules =
            new ArrayList<RouteHeaderRule>();
}
