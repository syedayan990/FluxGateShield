package in.FluxGateShield.Analytics.Event;

/**
 * A traffic event that can never be processed (unreadable JSON, missing eventId).
 * Registered as NOT retryable in KafkaConfig: the record goes straight to gateway-traffic-events.DLT
 * with its original key, payload and headers, instead of being retried or silently skipped.
 */
public class InvalidTrafficEventException extends RuntimeException {

    public InvalidTrafficEventException(String message) {
        super(message);
    }

    public InvalidTrafficEventException(String message, Throwable cause) {
        super(message, cause);
    }
}
