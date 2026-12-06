package in.FluxGateShield.Gateway.Controller;

import in.FluxGateShield.Gateway.Service.GatewayService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class GatewayController {

    private final GatewayService gatewayService;

    public GatewayController(GatewayService gatewayService) {
        this.gatewayService = gatewayService;
    }

    @RequestMapping("/**")
    // CHANGED: ResponseEntity<?> because a streamed route (policies.streaming) returns a StreamingResponseBody
    public ResponseEntity<?> proxy(HttpServletRequest request) {
          return gatewayService.handle(request);
    }
}
