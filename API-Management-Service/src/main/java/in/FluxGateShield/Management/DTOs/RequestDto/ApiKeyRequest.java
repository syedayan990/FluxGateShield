package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class ApiKeyRequest {

    /** e.g. "production server" - helps to know which key to revoke later */
    @Size(max = 100)
    private String label;

    /** null = never expires */
    @Min(1)
    @Max(3650)
    private Integer expiresInDays;

    /** AUD-9: unknown JSON field -> 400 instead of being ignored (same rule as RouteRequest, B4). */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
