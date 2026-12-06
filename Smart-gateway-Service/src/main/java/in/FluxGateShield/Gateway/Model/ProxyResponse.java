package in.FluxGateShield.Gateway.Model;

import lombok.AllArgsConstructor;
import lombok.Getter;
import org.springframework.http.HttpHeaders;

/**
 * The answer that came back from the backend (target) service.
 * Headers are mutable on purpose: RESPONSE header rules are applied on them
 * before the answer is sent to the client.
 */
@Getter
@AllArgsConstructor
public class ProxyResponse {

    private final int statusCode;
    private final HttpHeaders headers;
    private final byte[] body;
}
