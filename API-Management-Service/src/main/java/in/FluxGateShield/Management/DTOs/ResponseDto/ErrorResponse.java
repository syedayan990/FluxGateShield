package in.FluxGateShield.Management.DTOs.ResponseDto;

import lombok.AllArgsConstructor;
import lombok.Getter;

import java.time.LocalDateTime;
import java.util.Map;

@Getter
@AllArgsConstructor
public class ErrorResponse {

    /// what inside in this
    ///1- status , 2-message , 3-Error, 4-timestamp
    private int status;
    private String message;
    private Map<String, String> errors;
    private LocalDateTime timestamp;
}
