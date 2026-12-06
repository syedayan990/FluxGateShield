package in.FluxGateShield.Management.DTOs.RequestDto;


import com.fasterxml.jackson.annotation.JsonAnySetter;
import in.FluxGateShield.Management.Exception.UnknownJsonFieldException;
import jakarta.validation.constraints.NotNull;
import lombok.Setter;


@Setter
public class RouteStatusRequest {

    // BUG FIX (B3): was a primitive boolean, so a missing "active" silently became false (route deactivated,
    // version bumped, Kafka event published) and @NotNull could never fail. Boolean + @NotNull -> 400.
    @NotNull
    private Boolean active;

    public Boolean getActive() {
        return active;
    }

    /** BUG FIX (B4): unknown JSON field (e.g. "requestsPerMinute") -> 400 instead of being ignored. */
    @JsonAnySetter
    void rejectUnknownField(String name, Object value) {
        throw new UnknownJsonFieldException(name);
    }
}
