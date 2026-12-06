
package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;

import in.FluxGateShield.Management.Entity.ApiRoutes;
import in.FluxGateShield.Management.Entity.RouteHeaderRule;

import lombok.Getter;
import lombok.Setter;
import lombok.AllArgsConstructor;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

@Getter
@Setter
@AllArgsConstructor
public class RouteResponse {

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

    private Set<String> allowedMethods;
    private List<HeaderRuleResponse> headerRules;

    private LocalDateTime createdAt;
    private LocalDateTime updatedAt;
    // NEW: consumer authentication of the route (also read by the gateway)
    private String authMode;
    private String jwtIssuer;
    private String jwtJwksUri;
    private String jwtAudience;
    private String jwtClientClaim;
    // NEW: advanced policies (null = none)
    private RoutePolicies policies;


    public static RouteResponse from(ApiRoutes route) {

        List<HeaderRuleResponse> routeHeaderRules =
                new ArrayList<>();

        for (RouteHeaderRule routeHeaderRule : route.getHeaderRules()) {

            routeHeaderRules.add(
                    HeaderRuleResponse.from(routeHeaderRule)
            );
        }

        return new RouteResponse(
                route.getId(),
                route.getOrganization().getId(),
                route.getRouteId(),
                route.getName(),
                route.getPathPattern(),
                route.getTargetBasedUrl(),
                route.getTargetPathPrefix(),
                route.getRequestPerMinute(),
                route.getResponseTimeoutMs(),
                route.isIdempotencyEnable(),
                route.isActive(),
                route.getConfigurationVersion(),
                route.getAllowedMethods(),
                routeHeaderRules,
                route.getCreatedAt(),
                route.getUpdatedAt(),
                route.getAuthMode() == null ? "NONE" : route.getAuthMode().name(),
                route.getJwtIssuer(),
                route.getJwtJwksUri(),
                route.getJwtAudience(),
                route.getJwtClientClaim(),
                route.getAdvancedPolicies()
        );
    }
}
