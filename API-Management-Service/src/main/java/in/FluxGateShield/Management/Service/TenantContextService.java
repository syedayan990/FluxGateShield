package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.OrganizationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

@Component
/// this is helper class only so this is why this is component
public class TenantContextService {

    private OrganizationRepository organizationRepository;

    public TenantContextService(OrganizationRepository organizationRepository) {
        this.organizationRepository = organizationRepository;
    }

    /// this will fetch organization entity information
    public Organization getOrganization() {
        Authentication authentication = SecurityContextHolder
                .getContext().getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken)) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant Identity is missing");
        }

        Long organizationId = ((JwtAuthenticationToken) authentication).getToken()
                .getClaim("organizationId");

        if (organizationId == null) {
            throw new ApiException(HttpStatus.FORBIDDEN, "Tenant Identity is missing");
        }

        Organization organization = organizationRepository.findById(organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.FORBIDDEN,
                                                             "Organization not found"));

        if (organization.getStatus() != OrganizationStatus.ACTIVE) {
            throw new ApiException(HttpStatus.FORBIDDEN, "The organization is not active");
        }

        return organization;
    }
}
