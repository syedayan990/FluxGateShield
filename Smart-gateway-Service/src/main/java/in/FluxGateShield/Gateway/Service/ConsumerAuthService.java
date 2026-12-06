package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayConsumer;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.AuthenticatedConsumer;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.SignatureAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * STEP "who is calling?" of the pipeline.
 * <pre>
 *   route.authMode = NONE           -> null (anonymous, old behaviour)
 *   route.authMode = API_KEY        -> header X-API-Key, compared as SHA-256 hash with the ConsumerRegistry
 *   route.authMode = JWT            -> Authorization: Bearer token, signature checked with the tenant's JWKS,
 *                                      iss / exp / (aud) validated, client id claim mapped to a consumer
 *   route.authMode = API_KEY_OR_JWT -> X-API-Key if present, otherwise Bearer token
 * </pre>
 * 401 = no / wrong credentials, 403 = valid credentials but not allowed for this API.
 */
@Slf4j
@Service
public class ConsumerAuthService {

    public static final String API_KEY_HEADER = "X-API-Key";

    private final ConsumerRegistry consumerRegistry;
    private final RestTemplate jwksClient;

    /** One decoder per (jwks uri, issuer, audience). Each decoder caches the downloaded public keys. */
    private final Map<String, JwtDecoder> decoders = new ConcurrentHashMap<>();

    public ConsumerAuthService(ConsumerRegistry consumerRegistry,
                               @Value("${gateway.auth.jwks-timeout-ms:3000}") long jwksTimeoutMs) {
        this.consumerRegistry = consumerRegistry;
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(jwksTimeoutMs));
        factory.setReadTimeout(Duration.ofMillis(jwksTimeoutMs));
        this.jwksClient = new RestTemplate(factory);
    }

    /** @return the caller, or null when the route does not require authentication */
    public AuthenticatedConsumer authenticate(GatewayRoute route, HttpServletRequest request) {
        String mode = route.getAuthMode() == null ? "NONE" : route.getAuthMode().toUpperCase(Locale.ROOT);
        String apiKey = request.getHeader(API_KEY_HEADER);
        String bearer = bearerToken(request);

        return switch (mode) {
            case "NONE" -> null;
            case "API_KEY" -> byApiKey(route, apiKey);
            case "JWT" -> byJwt(route, bearer);
            case "API_KEY_OR_JWT" -> {
                if (apiKey != null && !apiKey.isBlank()) {
                    yield byApiKey(route, apiKey);
                }
                if (bearer != null) {
                    yield byJwt(route, bearer);
                }
                throw unauthorized("Send an '" + API_KEY_HEADER + "' header or an 'Authorization: Bearer <token>' header",
                        "ApiKey header=\"" + API_KEY_HEADER + "\", Bearer");
            }
            default -> {
                // unknown value from Management: fail closed, never let traffic through unchecked
                log.error("Route {} has unknown authMode '{}'", route.getRouteId(), route.getAuthMode());
                throw new GatewayPolicyException(HttpStatus.INTERNAL_SERVER_ERROR, GatewayOutcome.GATEWAY_ERROR,
                        "Route authentication is misconfigured");
            }
        };
    }

    // ------------------------------------------------------------------ API key

    private AuthenticatedConsumer byApiKey(GatewayRoute route, String apiKey) {
        if (apiKey == null || apiKey.isBlank()) {
            throw unauthorized("This API requires an '" + API_KEY_HEADER + "' header",
                    "ApiKey header=\"" + API_KEY_HEADER + "\"");
        }
        ConsumerRegistry.KeyMatch match = consumerRegistry.findByKeyHash(sha256(apiKey.trim()))
                .orElseThrow(() -> unauthorized("Invalid API key", "ApiKey header=\"" + API_KEY_HEADER + "\""));
        if (match.isExpired(System.currentTimeMillis())) {
            throw unauthorized("API key has expired", "ApiKey header=\"" + API_KEY_HEADER + "\"");
        }
        GatewayConsumer consumer = match.consumer();
        if (!consumer.getOrganizationId().equals(route.getOrganizationId())) {
            // a valid key of tenant A must never open the APIs of tenant B
            throw forbidden("This API key does not belong to the organization of this API");
        }
        return toAuthenticated(consumer, "API_KEY");
    }

    // ------------------------------------------------------------------ JWT (OAuth 2 access token)

    private AuthenticatedConsumer byJwt(GatewayRoute route, String token) {
        if (token == null) {
            throw unauthorized("This API requires an 'Authorization: Bearer <token>' header", "Bearer");
        }
        if (route.getJwtJwksUri() == null || route.getJwtIssuer() == null) {
            log.error("Route {} uses JWT but has no jwtJwksUri / jwtIssuer", route.getRouteId());
            throw new GatewayPolicyException(HttpStatus.INTERNAL_SERVER_ERROR, GatewayOutcome.GATEWAY_ERROR,
                    "Route authentication is misconfigured");
        }

        Jwt jwt;
        try {
            jwt = decoder(route).decode(token);
        } catch (BadJwtException exception) {
            // wrong signature, expired, wrong issuer / audience, malformed ...
            throw unauthorized("Invalid access token: " + exception.getMessage(),
                    "Bearer error=\"invalid_token\"");
        } catch (JwtException exception) {
            // could not download the public keys (OAuth server down / wrong JWKS URL)
            log.warn("Route {}: token could not be verified: {}", route.getRouteId(), exception.getMessage());
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE, GatewayOutcome.POLICY_UNAVAILABLE,
                    "Token verification is temporarily unavailable");
        }

        String claim = route.getJwtClientClaim() == null || route.getJwtClientClaim().isBlank()
                ? "azp" : route.getJwtClientClaim();
        String clientId = jwt.getClaimAsString(claim);
        if (clientId == null || clientId.isBlank()) {
            throw forbidden("Access token has no '" + claim + "' claim");
        }
        GatewayConsumer consumer = consumerRegistry.findByJwtClient(route.getOrganizationId(), clientId)
                .orElseThrow(() -> forbidden("Client '" + clientId + "' is not registered as a consumer of this API"));
        return toAuthenticated(consumer, "JWT");
    }

    private JwtDecoder decoder(GatewayRoute route) {
        String cacheKey = route.getJwtJwksUri() + "|" + route.getJwtIssuer() + "|" + route.getJwtAudience();
        return decoders.computeIfAbsent(cacheKey, key -> {
            NimbusJwtDecoder decoder = NimbusJwtDecoder.withJwkSetUri(route.getJwtJwksUri())
                    .jwsAlgorithm(SignatureAlgorithm.RS256)
                    .jwsAlgorithm(SignatureAlgorithm.RS384)
                    .jwsAlgorithm(SignatureAlgorithm.RS512)
                    .jwsAlgorithm(SignatureAlgorithm.PS256)
                    .jwsAlgorithm(SignatureAlgorithm.ES256)
                    .jwsAlgorithm(SignatureAlgorithm.ES384)
                    .restOperations(jwksClient)
                    .build();

            List<OAuth2TokenValidator<Jwt>> validators = new ArrayList<>();
            validators.add(JwtValidators.createDefaultWithIssuer(route.getJwtIssuer()));   // exp, nbf, iss
            String audience = route.getJwtAudience();
            if (audience != null && !audience.isBlank()) {
                validators.add(new JwtClaimValidator<Object>(JwtClaimNames.AUD, aud ->
                        aud instanceof Collection<?> list ? list.contains(audience) : audience.equals(aud)));
            }
            decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(validators));
            return decoder;
        });
    }

    // ------------------------------------------------------------------ helpers

    private static AuthenticatedConsumer toAuthenticated(GatewayConsumer consumer, String method) {
        return new AuthenticatedConsumer(consumer.getConsumerId(), consumer.getOrganizationId(), consumer.getName(),
                consumer.getPlanName(), consumer.getRequestsPerMinute(), consumer.getRequestsPerDay(),
                consumer.getRequestsPerMonth(), method);
    }

    private static String bearerToken(HttpServletRequest request) {
        String header = request.getHeader(HttpHeaders.AUTHORIZATION);
        if (header == null || header.length() < 8 || !header.regionMatches(true, 0, "Bearer ", 0, 7)) {
            return null;
        }
        String token = header.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private static GatewayPolicyException unauthorized(String message, String challenge) {
        HttpHeaders headers = new HttpHeaders();
        headers.set(HttpHeaders.WWW_AUTHENTICATE, challenge);
        return new GatewayPolicyException(HttpStatus.UNAUTHORIZED, GatewayOutcome.UNAUTHORIZED, message, headers);
    }

    private static GatewayPolicyException forbidden(String message) {
        return new GatewayPolicyException(HttpStatus.FORBIDDEN, GatewayOutcome.FORBIDDEN, message);
    }

    /** Must be the same as ConsumerService.sha256 in API-Management-Service. */
    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 not available", exception);
        }
    }
}
