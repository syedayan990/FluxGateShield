package in.FluxGateShield.Management.DTOs.RequestDto;

import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

/** Leave a limit empty (null) for "no limit in that window". */
@Getter
@Setter
public class PlanRequest {

    @NotBlank
    @Size(min = 2, max = 100)
    private String name;

    @Size(max = 500)
    private String description;

    @Min(value = 1, message = "must be at least 1 (leave empty for no limit)")
    private Integer requestsPerMinute;

    @Min(value = 1, message = "must be at least 1 (leave empty for no limit)")
    private Integer requestsPerDay;

    @Min(value = 1, message = "must be at least 1 (leave empty for no limit)")
    private Integer requestsPerMonth;

    /** AUD-9: unknown JSON field -> 400 instead of being ignored (same rule as RouteRequest, B4). */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
