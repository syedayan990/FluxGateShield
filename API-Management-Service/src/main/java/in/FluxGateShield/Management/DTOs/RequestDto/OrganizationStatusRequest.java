package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;

import in.FluxGateShield.Management.Entity.OrganizationStatus;
import jakarta.validation.constraints.NotNull;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class OrganizationStatusRequest {

    @NotNull(message = "Organization status is required")
    private OrganizationStatus status;

    /** AUD-9: unknown JSON field -> 400 instead of being ignored (same rule as RouteRequest, B4). */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
