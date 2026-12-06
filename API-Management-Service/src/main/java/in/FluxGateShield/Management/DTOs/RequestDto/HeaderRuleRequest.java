package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class HeaderRuleRequest {   /// ye isliye bnaya hai taki RouteRequest mai from method call kr sake

    @NotBlank
    @Size(max = 20)
    private String direction;

    @NotBlank
    @Size(max = 20)
    private String action;

    @NotBlank
    @Size(max = 200)
    private String headerName;

    @Size(max = 2000)
    private String headerValue;

    /** AUD-9: unknown JSON field -> 400 instead of being ignored (same rule as RouteRequest, B4). */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
