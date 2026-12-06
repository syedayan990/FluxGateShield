package in.FluxGateShield.Gateway.DTOs.ResponseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.Setter;

import java.time.Instant;

@Getter
@Setter
@AllArgsConstructor
public class HealthResponse {

    private String serviceName;
    private String serviceDescription;
    private String healthStatus;
    private int routesLoaded;              // how many active routes the gateway knows right now
    private Instant lastConfigRefresh;     // null = could not load routes from Management yet
}
