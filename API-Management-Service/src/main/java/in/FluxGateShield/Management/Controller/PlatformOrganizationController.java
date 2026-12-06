package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.OrganizationRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.OrganizationStatusRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.TenantAdminRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.OrganizationResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.TenantAdminResponse;
import in.FluxGateShield.Management.Service.OrganizationService;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/platform/organization")
public class PlatformOrganizationController {

    private OrganizationService organizationService;

    public PlatformOrganizationController(OrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    //---------------------------------------------------------------------
    // platform_admin perform CRUD -- operation on organization and
    // 1-create , 2-read all , 3-real one, 4-update, 5-patch, delete(soft delete)
    // ----------------------------------------------------------------------------------

    @PostMapping
    public ResponseEntity<OrganizationResponse> create(
            @Valid @RequestBody OrganizationRequest organizationRequest
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(organizationService.create(organizationRequest));
    }

    @GetMapping
    public ResponseEntity<List<OrganizationResponse>> findAll() {
        return ResponseEntity.status(HttpStatus.OK).body(organizationService.findAll());
    }

    @GetMapping("/{id}")
    public ResponseEntity<OrganizationResponse> findById(
            @PathVariable Long id
    ) {
        return ResponseEntity.status(HttpStatus.OK).body(organizationService.findById(id));
    }

    @PutMapping("/{id}")   // BUG FIX: "/{id}" was missing, so @PathVariable id could never be bound
    public ResponseEntity<OrganizationResponse> update(
            @PathVariable Long id,
            @Valid @RequestBody OrganizationRequest organizationRequest
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(organizationService.update(id, organizationRequest));
    }

    @PatchMapping("/{id}/status")
    public ResponseEntity<OrganizationResponse> changeStatus(
            @PathVariable Long id,
            @Valid @RequestBody
            OrganizationStatusRequest organizationStatusRequest
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(organizationService.changeStatus(id, organizationStatusRequest));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(
            @PathVariable Long id
    ) {
        organizationService.delete(id);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }


    //---------------------------------------------------------------------
    // platform_admin perform CRUD -- operation on tenant_admin
    // 1-create , 2-read all , 3-real one, 4-update, 5-patch, delete(soft delete)
    // ------------------------------------------------------------------------------

    @PostMapping("/{organizationId}/tenant-admin")
    public ResponseEntity<TenantAdminResponse> createTenantAdmin(
            @PathVariable Long organizationId,
            @Valid @RequestBody TenantAdminRequest tenantAdminRequest
    ) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(organizationService.createTenantAdmin
                        (organizationId, tenantAdminRequest));
    }

    @GetMapping("/{organizationId}/tenant-admin")
    public ResponseEntity<TenantAdminResponse> getTenantAdmin(
            @PathVariable Long organizationId) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(organizationService.getTenantAdmin
                        (organizationId));
    }

    @PutMapping("/{organizationId}/tenant-admin")
    public ResponseEntity<TenantAdminResponse> updateTenantAdmin(
            @PathVariable Long organizationId,
            @Valid @RequestBody TenantAdminRequest tenantAdminRequest
    ) {
        return ResponseEntity.status(HttpStatus.OK)
                .body(organizationService.updateTenantAdmin
                        (organizationId, tenantAdminRequest));
    }

    @DeleteMapping("/{organizationId}/tenant-admin")
    public ResponseEntity<Void> deleteTenantAdmin(@PathVariable Long organizationId) {
        organizationService.deleteTenantAdmin(organizationId);
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
    }
}
