package in.FluxGateShield.Analytics.Exception;

import lombok.Getter;
import org.springframework.http.HttpStatus;

/** Throw this from any service to return a clean JSON error with the given status. */
@Getter
public class ApiException extends RuntimeException {

    private final HttpStatus status;

    public ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }
}
