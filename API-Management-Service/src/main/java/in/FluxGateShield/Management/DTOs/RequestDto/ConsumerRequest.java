package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ConsumerRequest {

    @NotBlank
    @Size(min = 2, max = 100)
    private String name;

    @Size(max = 500)
    private String description;

    @NotNull(message = "Choose a plan")
    private Long planId;

    /** Optional: OAuth client id, for routes that accept JWTs. */
    @Size(max = 200)
    private String jwtClientId;

    /** null = true */
    private Boolean enabled;

    /** AUD-9: unknown JSON field -> 400 instead of being ignored (same rule as RouteRequest, B4). */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
