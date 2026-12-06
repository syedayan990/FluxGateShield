package in.FluxGateShield.Gateway.Exception;

import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import lombok.Getter;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;

/**
 * Thrown when the gateway decides to STOP a request and answer the client itself
 * (route not found, rate limited, backend timeout, ...).
 * <p>
 * GatewayService catches it in one place and turns it into a JSON error response,
 * so every step of the pipeline can simply "throw" instead of building responses.
 */
@Getter
public class GatewayPolicyException extends RuntimeException {

    private final HttpStatus status;
    private final GatewayOutcome outcome;

    /** Extra headers to send back, e.g. Retry-After for rate limiting or Allow for 405. */
    private final HttpHeaders headers;

    public GatewayPolicyException(HttpStatus status, GatewayOutcome outcome, String message) {
        this(status, outcome, message, new HttpHeaders());
    }

    public GatewayPolicyException(HttpStatus status,
                                  GatewayOutcome outcome,
                                  String message,
                                  HttpHeaders headers) {
        super(message);
        this.status = status;
        this.outcome = outcome;
        this.headers = headers == null ? new HttpHeaders() : headers;
    }
}
