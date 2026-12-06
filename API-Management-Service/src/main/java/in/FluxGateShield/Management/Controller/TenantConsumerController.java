package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.ApiKeyRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.ConsumerRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.PlanRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.ApiKeyCreatedResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.ApiKeyResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.ConsumerResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.PlanResponse;
import in.FluxGateShield.Management.Service.ConsumerService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * Tenant admin manages who may call his APIs (role TENANT_ADMIN, see SecurityConfig "/api/tenant/**").
 * <pre>
 *   /api/tenant/plans                          GET, POST
 *   /api/tenant/plans/{id}                     PUT, DELETE
 *   /api/tenant/consumers                      GET, POST
 *   /api/tenant/consumers/{id}                 PUT, DELETE
 *   /api/tenant/consumers/{id}/keys            GET, POST  (POST returns the secret key ONCE)
 *   /api/tenant/consumers/{id}/keys/{keyId}    DELETE     (revoke)
 * </pre>
 */
@RestController
@RequestMapping("/api/tenant")
public class TenantConsumerController {

    private final ConsumerService consumerService;

    public TenantConsumerController(ConsumerService consumerService) {
        this.consumerService = consumerService;
    }

    // ---------------------------------------------------------------- plans
    @GetMapping("/plans")
    public ResponseEntity<List<PlanResponse>> findPlans() {
        return ResponseEntity.ok(consumerService.findPlans());
    }

    @PostMapping("/plans")
    public ResponseEntity<PlanResponse> createPlan(@Valid @RequestBody PlanRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(consumerService.createPlan(request));
    }

    @PutMapping("/plans/{id}")
    public ResponseEntity<PlanResponse> updatePlan(@PathVariable Long id, @Valid @RequestBody PlanRequest request) {
        return ResponseEntity.ok(consumerService.updatePlan(id, request));
    }

    @DeleteMapping("/plans/{id}")
    public ResponseEntity<Void> deletePlan(@PathVariable Long id) {
        consumerService.deletePlan(id);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- consumers
    @GetMapping("/consumers")
    public ResponseEntity<List<ConsumerResponse>> findConsumers() {
        return ResponseEntity.ok(consumerService.findConsumers());
    }

    @PostMapping("/consumers")
    public ResponseEntity<ConsumerResponse> createConsumer(@Valid @RequestBody ConsumerRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(consumerService.createConsumer(request));
    }

    @PutMapping("/consumers/{id}")
    public ResponseEntity<ConsumerResponse> updateConsumer(@PathVariable Long id,
                                                           @Valid @RequestBody ConsumerRequest request) {
        return ResponseEntity.ok(consumerService.updateConsumer(id, request));
    }

    @DeleteMapping("/consumers/{id}")
    public ResponseEntity<Void> deleteConsumer(@PathVariable Long id) {
        consumerService.deleteConsumer(id);
        return ResponseEntity.noContent().build();
    }

    // ---------------------------------------------------------------- api keys
    @GetMapping("/consumers/{id}/keys")
    public ResponseEntity<List<ApiKeyResponse>> findKeys(@PathVariable Long id) {
        return ResponseEntity.ok(consumerService.findKeys(id));
    }

    @PostMapping("/consumers/{id}/keys")
    public ResponseEntity<ApiKeyCreatedResponse> createKey(@PathVariable Long id,
                                                           @Valid @RequestBody ApiKeyRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(consumerService.createKey(id, request));
    }

    @DeleteMapping("/consumers/{id}/keys/{keyId}")
    public ResponseEntity<Void> revokeKey(@PathVariable Long id, @PathVariable Long keyId) {
        consumerService.revokeKey(id, keyId);
        return ResponseEntity.noContent().build();
    }
}
