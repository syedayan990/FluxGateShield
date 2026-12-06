package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class TenantAdminRequest {

    @NotBlank
    @Size(min = 4, max = 100)
    private String username;

    @NotBlank
    @Size(min = 6, max = 100)
    private String password;

    private boolean enabled = true;

    /** BUG FIX (B4): unknown JSON field -> 400 instead of being ignored. */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
