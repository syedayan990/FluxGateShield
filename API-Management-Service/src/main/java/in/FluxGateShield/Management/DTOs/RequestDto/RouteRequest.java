package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import lombok.Getter;
import lombok.Setter;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Getter
@Setter
public class RouteRequest {

    @NotBlank
    @Size(max = 100)
    private String routeId;

    @NotBlank
    @Size(min = 4, max = 100)
    private String name;

    @NotBlank
    @Size(min = 2, max = 100)
    private String pathPattern;

    @NotBlank
    @Size(max = 1000)
    private String targetBasedUrl;

    @NotBlank
    @Size(max = 500)
    private String targetPathPrefix;

    @NotNull(message = "Request per minute is required")
    @Min(value = 1, message = "Request per minute must be at least 1")
    private Integer requestPerMinute;

    @NotNull
    @Min(1)
    private Integer responseTimeoutMs;

    private boolean idempotencyEnable;
    private boolean active;

    @NotEmpty
    private Set<@NotBlank String> allowedMethods = new HashSet<>();

    /// NONE | API_KEY | JWT | API_KEY_OR_JWT - required (AUD-7: no silent default to NONE, checked in RouteService.validate)
    @Size(max = 20)
    private String authMode;

    /// NEW: only used when authMode is JWT or API_KEY_OR_JWT
    @Size(max = 500)
    private String jwtIssuer;

    @Size(max = 1000)
    private String jwtJwksUri;

    @Size(max = 200)
    private String jwtAudience;

    @Size(max = 100)
    private String jwtClientClaim;

    /// NEW: advanced policies (optional, null = none). See RoutePolicies for the JSON shape.
    @Valid
    private RoutePolicies policies;

    @NotNull
    private List<@Valid HeaderRuleRequest> headerRules =
            new ArrayList<HeaderRuleRequest>();

    /** BUG FIX (B4): unknown JSON field (e.g. "requestsPerMinute", "targetBaseUrl") -> 400 instead of being ignored. */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }

}
