package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Entity.Organization;
import lombok.AllArgsConstructor;
import lombok.Getter;

@Getter
@AllArgsConstructor
public class TenantAdminResponse {

    private Long id;
    private Long organizationId;
    private String username;
    private boolean enabled;

    public static TenantAdminResponse from(ManagementUser managementUser) {
        return new TenantAdminResponse(managementUser.getId()
                , managementUser.getOrganization().getId()
                , managementUser.getUsername()
                , managementUser.isEnabled());

    }
}
