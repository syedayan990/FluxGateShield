package in.FluxGateShield.Gateway.Model;

import org.springframework.http.HttpHeaders;

import java.io.InputStream;

/**
 * NEW - backend answer whose body is NOT read into memory (policies.streaming).
 * The body is copied to the client chunk by chunk (SSE events, big downloads).
 * Whoever does not send the body to the client must close it.
 */
public record StreamingProxyResponse(int statusCode, HttpHeaders headers, InputStream body) {
}
