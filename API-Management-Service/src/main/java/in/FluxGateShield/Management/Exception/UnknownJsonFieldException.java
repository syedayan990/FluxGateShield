package in.FluxGateShield.Management.Exception;

import lombok.Getter;

/**
 * BUG FIX (B4): thrown by the {@code @JsonAnySetter} of strict request DTOs (RouteRequest, RouteStatusRequest,
 * TenantAdminRequest) when the JSON contains a property the DTO does not have, e.g. "requestsPerMinute"
 * instead of "requestPerMinute". GlobalExceptionHandler turns it into 400 naming the field.
 * <p>
 * Why not {@code @JsonIgnoreProperties(ignoreUnknown = false)}: that is only the annotation's default and does
 * not force a failure while FAIL_ON_UNKNOWN_PROPERTIES is disabled (Jackson 3 / Spring Boot default), so unknown
 * fields would still be ignored. The global setting is deliberately left unchanged.
 */
@Getter
public class UnknownJsonFieldException extends RuntimeException {

    private final String fieldName;

    public UnknownJsonFieldException(String fieldName) {
        super("Unknown field '" + fieldName + "'");
        this.fieldName = fieldName;
    }
}
