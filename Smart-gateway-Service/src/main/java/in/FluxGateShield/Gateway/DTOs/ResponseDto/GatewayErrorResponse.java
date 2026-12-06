package in.FluxGateShield.Gateway.DTOs.ResponseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;

/** JSON body the gateway returns whenever it stops a request itself. */
@Getter
@AllArgsConstructor
public class GatewayErrorResponse {

    private int status;
    private String error;          // machine-readable reason, e.g. RATE_LIMITED
    private String message;        // human-readable explanation
    private String correlationId;  // give this to support to trace the request
    private LocalDateTime timestamp;
}
