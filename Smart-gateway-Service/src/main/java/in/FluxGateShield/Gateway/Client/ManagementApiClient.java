package in.FluxGateShield.Gateway.Client;

import in.FluxGateShield.Gateway.DTOs.GatewayConsumer;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RequestDto.LoginRequest;
import in.FluxGateShield.Gateway.DTOs.ResponseDto.LoginResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * Talks to the API Management Service as the technical user "gateway-service"
 * (role GATEWAY_SERVICE).
 * <ol>
 *   <li>POST /api/auth/login        -> JWT token (cached until 30s before it expires)</li>
 *   <li>GET  /api/gateway/routes    -> all ACTIVE routes of ACTIVE organizations</li>
 * </ol>
 */
@Slf4j
@Component
public class ManagementApiClient {

    private final RestClient restClient;
    private final String username;
    private final String password;

    private String token;
    private Instant expiresAt;

    public ManagementApiClient(@Value("${management.api.base-url}") String baseUrl,
                               @Value("${management.api.username}") String username,
                               @Value("${management.api.password}") String password,
                               @Value("${management.api.timeout-ms:5000}") long timeoutMs) {

        // Timeouts: without them a hanging Management Service would block the gateway forever.
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofMillis(timeoutMs));
        requestFactory.setReadTimeout(Duration.ofMillis(timeoutMs));

        this.restClient = RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory)
                .build();
        this.username = username;
        this.password = password;
    }

    public List<GatewayRoute> fetchActiveRoutes() {
        ensureToken();
        try {
            return requestRoutes();
        } catch (HttpClientErrorException exception) {
            // token was revoked / secret changed -> log in once more and retry
            if (exception.getStatusCode() != HttpStatus.UNAUTHORIZED) {
                throw exception;
            }
            authenticate();
            return requestRoutes();
        }
    }

    /** NEW: consumers with their plan quotas and API key hashes (GET /api/gateway/consumers). */
    public List<GatewayConsumer> fetchConsumers() {
        ensureToken();
        try {
            return requestConsumers();
        } catch (HttpClientErrorException exception) {
            if (exception.getStatusCode() != HttpStatus.UNAUTHORIZED) {
                throw exception;
            }
            authenticate();
            return requestConsumers();
        }
    }

    private List<GatewayConsumer> requestConsumers() {
        List<GatewayConsumer> consumers = restClient.get()
                .uri("/api/gateway/consumers")
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<List<GatewayConsumer>>() {
                });
        // AUD-6: a missing/null body is a FAILURE (the loader keeps the last good configuration); a real [] is valid
        if (consumers == null) {
            throw new IllegalStateException("Management returned no consumer list (empty or null response body)");
        }
        return consumers;
    }

    /** Logs in only when we have no token or it expires in the next 30 seconds. */
    private synchronized void ensureToken() {
        if (token == null || expiresAt == null || Instant.now().plusSeconds(30).isAfter(expiresAt)) {
            authenticate();
        }
    }

    private synchronized void authenticate() {
        LoginResponse response = restClient.post()
                .uri("/api/auth/login")
                .body(new LoginRequest(username, password))
                .retrieve()
                .body(LoginResponse.class);

        if (response == null || response.getToken() == null) {
            throw new IllegalStateException("Management login returned no token");
        }
        if (!"GATEWAY_SERVICE".equals(response.getRole())) {
            throw new IllegalStateException("Expected role GATEWAY_SERVICE but got: " + response.getRole());
        }
        token = response.getToken();
        long seconds = response.getExpireInSeconds() == null ? 300 : response.getExpireInSeconds();
        expiresAt = Instant.now().plusSeconds(seconds);
        log.info("Gateway logged in to Management Service, token valid for {} s", seconds);
    }

    private List<GatewayRoute> requestRoutes() {
        List<GatewayRoute> routes = restClient.get()
                .uri("/api/gateway/routes")
                .header("Authorization", "Bearer " + token)
                .retrieve()
                .body(new ParameterizedTypeReference<List<GatewayRoute>>() {
                });
        // AUD-6: a missing/null body used to become List.of() and wiped ALL routes; now the refresh fails and the
        // last good configuration is kept. A real JSON [] ("no active routes") is still accepted.
        if (routes == null) {
            throw new IllegalStateException("Management returned no route list (empty or null response body)");
        }
        return routes;
    }
}
