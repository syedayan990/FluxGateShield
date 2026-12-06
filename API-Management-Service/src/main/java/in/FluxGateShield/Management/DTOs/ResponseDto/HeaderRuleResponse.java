package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.Entity.RouteHeaderRule;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class HeaderRuleResponse {  /// ye isliye bnaya hai taki RouteResponse mai from method call kr sake

    private Long id;
    private String direction;
    private String action;
    private String headerName;
    private String headerValue;

    public static HeaderRuleResponse from(
            RouteHeaderRule routeHeaderRule) {
        return new HeaderRuleResponse(
                routeHeaderRule.getId(),
                routeHeaderRule.getDirection(),
                routeHeaderRule.getAction(),
                routeHeaderRule.getHeaderName(),
                routeHeaderRule.getHeaderValue()
        );
    }
}
