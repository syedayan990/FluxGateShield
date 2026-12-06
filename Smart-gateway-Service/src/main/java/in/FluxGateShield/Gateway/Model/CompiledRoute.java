package in.FluxGateShield.Gateway.Model;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;
import org.springframework.web.util.pattern.PathPattern;

@Getter
@Setter
@AllArgsConstructor
public class CompiledRoute {

    private GatewayRoute gatewayRoute;
    private PathPattern pathPattern;
    private String sourcePathPrefix;

}
