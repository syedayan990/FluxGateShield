package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.ResponseDto.GatewayConsumerResponse;
import in.FluxGateShield.Management.Service.ConsumerService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Read by the Smart Gateway (role GATEWAY_SERVICE) together with /api/gateway/routes. */
@RestController
@RequestMapping("/api/gateway/consumers")
public class GatewayConsumerController {

    private final ConsumerService consumerService;

    public GatewayConsumerController(ConsumerService consumerService) {
        this.consumerService = consumerService;
    }

    @GetMapping
    public ResponseEntity<List<GatewayConsumerResponse>> getConsumers() {
        return ResponseEntity.ok(consumerService.findAllForGateway());
    }
}
