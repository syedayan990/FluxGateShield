package in.FluxGateShield.Management.Exception;

import in.FluxGateShield.Management.DTOs.ResponseDto.ErrorResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    @ExceptionHandler
    public ResponseEntity<ErrorResponse> handleException(ApiException exception) {

        return response(exception.getStatus(), exception.getMessage(), null);
    }

    /** SECURITY FIX (B9): login brute-force limit -> 429 + Retry-After (normal ErrorResponse body). */
    @ExceptionHandler(LoginRateLimitedException.class)
    public ResponseEntity<ErrorResponse> handleLoginRateLimited(LoginRateLimitedException exception) {
        ResponseEntity<ErrorResponse> base = response(exception.getStatus(), exception.getMessage(), null);
        return ResponseEntity.status(base.getStatusCode())
                .header("Retry-After", String.valueOf(exception.getRetryAfterSeconds()))
                .body(base.getBody());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ErrorResponse> handleValidationException
            (MethodArgumentNotValidException exception) {
        Map<String, String> errors = new LinkedHashMap<>();

        exception.getBindingResult().getFieldErrors()
                .forEach(error -> errors.put(error.getField(),
                        error.getDefaultMessage()));
        return response(HttpStatus.BAD_REQUEST, "Request validation failed", errors);
    }

    /** Broken / missing JSON body (was answered with 500 before). */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ErrorResponse> handleUnreadableBody(HttpMessageNotReadableException exception) {
        // BUG FIX (B4): an unknown field in a strict request DTO is reported by name (normal ErrorResponse format)
        for (Throwable cause = exception; cause != null && cause.getCause() != cause; cause = cause.getCause()) {
            if (cause instanceof UnknownJsonFieldException unknown) {
                String field = unknown.getFieldName() == null ? "" : unknown.getFieldName();
                if (field.length() > 100) {
                    field = field.substring(0, 100) + "...";
                }
                Map<String, String> errors = new LinkedHashMap<>();
                errors.put(field, "unknown field");
                return response(HttpStatus.BAD_REQUEST, "Unknown field '" + field + "'", errors);
            }
        }
        return response(HttpStatus.BAD_REQUEST, "Malformed or missing request body", null);
    }

    /** e.g. /api/platform/organization/abc/status where a number is expected (was 500 before). */
    @ExceptionHandler(TypeMismatchException.class)
    public ResponseEntity<ErrorResponse> handleTypeMismatch(TypeMismatchException exception) {
        return response(HttpStatus.BAD_REQUEST, "Invalid value for parameter '" + exception.getPropertyName() + "'", null);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ErrorResponse> handleUnexpectedException(Exception exception) {
        // Spring MVC client errors (404 unknown path, 405 wrong method, 415 media type, missing parameter, ...)
        // carry their own status: keep it instead of turning them into 500 (same rule as Analytics-Service).
        if (exception instanceof org.springframework.web.ErrorResponse springError) {
            HttpStatus status = HttpStatus.resolve(springError.getStatusCode().value());
            if (status != null && status.is4xxClientError()) {
                return response(status, status.getReasonPhrase(), null);
            }
        }
        // Real server error: log it (stack trace only in the log, never in the response body).
        log.error("Unexpected API Management error", exception);
        return response(HttpStatus.INTERNAL_SERVER_ERROR,
                "Unexpected server error", null);
    }

    /// hum bhoat sare exption bnane wale hai isliye ek helper function bna rhe hai response ka
    public ResponseEntity<ErrorResponse> response(HttpStatus status,
                                                  String message,
                                                  Map<String, String> errors) {
        ErrorResponse body = new ErrorResponse(status.value(), message,
                errors, LocalDateTime.now());
        return ResponseEntity.status(status).body(body);
    }
}
