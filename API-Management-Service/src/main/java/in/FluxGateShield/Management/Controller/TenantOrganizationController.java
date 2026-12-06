package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.OrganizationRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.TenantOrganizationRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.OrganizationResponse;
import in.FluxGateShield.Management.Service.OrganizationService;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/tenant/organization")
public class TenantOrganizationController {

    public OrganizationService organizationService;

    public TenantOrganizationController(OrganizationService organizationService) {
        this.organizationService = organizationService;
    }

    // 1- apni organization ko get kr pae
    @GetMapping
    public ResponseEntity<OrganizationResponse> getOwnOrganization(){
     return ResponseEntity.status(HttpStatus.OK)
             .body(organizationService.getOwnOrganization());
    }

    // 2- update organization name only not slug
    @PutMapping
    public ResponseEntity<OrganizationResponse> updateOwnOrganization
    (@Valid @RequestBody TenantOrganizationRequest tenantOrganizationRequest){
      return ResponseEntity.status(HttpStatus.OK)
              .body(organizationService.updateOwnOrganization(tenantOrganizationRequest));
    }

}
