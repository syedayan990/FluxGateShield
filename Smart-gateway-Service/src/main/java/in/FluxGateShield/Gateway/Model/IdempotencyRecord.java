package in.FluxGateShield.Gateway.Model;

import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.util.List;
import java.util.Map;

/**
 * What we save in Redis (as JSON) for one Idempotency-Key.
 * <pre>
 *   state = IN_PROGRESS  -> first request is still running, nothing to replay yet
 *   state = COMPLETED    -> statusCode / headers / body hold the saved backend answer
 * </pre>
 */
@Getter
@Setter
@NoArgsConstructor
public class IdempotencyRecord {

    public static final String IN_PROGRESS = "IN_PROGRESS";
    public static final String COMPLETED = "COMPLETED";

    private String state;
    private String requestHash;   // SHA-256 of method + path + query + body
    private int statusCode;
    private Map<String, List<String>> headers;
    private String bodyBase64;    // body is binary-safe this way
}
