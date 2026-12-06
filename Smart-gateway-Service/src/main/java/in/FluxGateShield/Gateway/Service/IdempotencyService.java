package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.IdempotencyRecord;
import in.FluxGateShield.Gateway.Model.ProxyResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Makes POST requests safe to retry.
 * <p>
 * Problem: a mobile app sends "POST /payments", the network drops, the app retries.
 * Without idempotency the customer is charged TWICE.
 * <p>
 * Solution: the client sends a unique "Idempotency-Key" header per logical operation.
 * <ol>
 *   <li>First request with key K  -> we mark K as IN_PROGRESS and forward it.</li>
 *   <li>Backend answers           -> we save the answer under K for 24h (COMPLETED).</li>
 *   <li>Retry with the same K     -> we return the SAVED answer, backend is NOT called again.</li>
 *   <li>Same K, different body    -> 422, the client is re-using a key by mistake.</li>
 *   <li>Same K while 1 is running -> 409, try again in a moment.</li>
 * </ol>
 * 5xx answers and timeouts are NOT saved, so the client can retry those for real.
 */
@Slf4j
@Service
public class IdempotencyService {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    public static final String REPLAY_HEADER = "Idempotent-Replayed";
    private static final int MAX_KEY_LENGTH = 255;

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final Duration lockTtl;
    private final Duration resultTtl;
    private final int maxStoredBodyBytes;

    public IdempotencyService(StringRedisTemplate redisTemplate,
                              ObjectMapper objectMapper,
                              @Value("${gateway.idempotency.lock-ttl-seconds:120}") long lockTtlSeconds,
                              @Value("${gateway.idempotency.result-ttl-hours:24}") long resultTtlHours,
                              @Value("${gateway.idempotency.max-stored-body-bytes:1048576}") int maxStoredBodyBytes) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.lockTtl = Duration.ofSeconds(lockTtlSeconds);
        this.resultTtl = Duration.ofHours(resultTtlHours);
        this.maxStoredBodyBytes = maxStoredBodyBytes;
    }

    /** A started idempotent request. replay != null means: answer from cache, skip the backend. */
    public record Ticket(String redisKey, String requestHash, ProxyResponse replay) {
        public boolean isReplay() {
            return replay != null;
        }
    }

    public boolean appliesTo(GatewayRoute route, String method) {
        return route.isIdempotencyEnable() && "POST".equalsIgnoreCase(method);
    }

    /** Step 1: reserve the key, or find a saved answer. */
    public Ticket begin(GatewayRoute route, String idempotencyKey,
                        String method, String path, String query, byte[] body, String callerIdentity) {

        validateKey(idempotencyKey);

        // NEW: callerIdentity in the key, so two consumers can never get each other's saved response
        String redisKey = "gateway:idem:" + route.getOrganizationId() + ":" + route.getRouteId()
                + ":" + callerIdentity.replace(':', '_') + ":" + idempotencyKey;
        String requestHash = hash(method, path, query, body);

        IdempotencyRecord inProgress = new IdempotencyRecord();
        inProgress.setState(IdempotencyRecord.IN_PROGRESS);
        inProgress.setRequestHash(requestHash);

        try {
            Boolean reserved = redisTemplate.opsForValue()
                    .setIfAbsent(redisKey, objectMapper.writeValueAsString(inProgress), lockTtl);

            if (Boolean.TRUE.equals(reserved)) {
                return new Ticket(redisKey, requestHash, null);   // first time we see this key
            }

            String json = redisTemplate.opsForValue().get(redisKey);
            if (json == null) {
                // the key expired between our two calls - simply treat it as a new request
                return begin(route, idempotencyKey, method, path, query, body, callerIdentity);
            }

            IdempotencyRecord existing = objectMapper.readValue(json, IdempotencyRecord.class);

            if (!requestHash.equals(existing.getRequestHash())) {
                throw new GatewayPolicyException(HttpStatus.UNPROCESSABLE_CONTENT,
                        GatewayOutcome.IDEMPOTENCY_MISMATCH,
                        "This Idempotency-Key was already used with a different request");
            }
            if (IdempotencyRecord.IN_PROGRESS.equals(existing.getState())) {
                throw new GatewayPolicyException(HttpStatus.CONFLICT,
                        GatewayOutcome.IDEMPOTENCY_CONFLICT,
                        "A request with this Idempotency-Key is still being processed");
            }
            return new Ticket(redisKey, requestHash, toResponse(existing));

        } catch (GatewayPolicyException exception) {
            throw exception;
        } catch (RuntimeException exception) {
            log.error("Idempotency store failed for route {}: {}", route.getRouteId(), exception.getMessage());
            throw new GatewayPolicyException(HttpStatus.SERVICE_UNAVAILABLE,
                    GatewayOutcome.POLICY_UNAVAILABLE, "Idempotency store is temporarily unavailable");
        }
    }

    /** Step 2a: backend answered with < 500 -> save the answer so retries get the same one. */
    public void complete(Ticket ticket, ProxyResponse response) {
        if (response.getStatusCode() >= 500) {
            release(ticket);
            return;
        }
        byte[] body = response.getBody() == null ? new byte[0] : response.getBody();
        if (body.length > maxStoredBodyBytes) {
            log.warn("Response too large to store for idempotency ({} bytes), key released", body.length);
            release(ticket);
            return;
        }

        IdempotencyRecord done = new IdempotencyRecord();
        done.setState(IdempotencyRecord.COMPLETED);
        done.setRequestHash(ticket.requestHash());
        done.setStatusCode(response.getStatusCode());
        done.setHeaders(toMap(response.getHeaders()));
        done.setBodyBase64(Base64.getEncoder().encodeToString(body));

        try {
            redisTemplate.opsForValue().set(ticket.redisKey(), objectMapper.writeValueAsString(done), resultTtl);
        } catch (RuntimeException exception) {
            // The client already has its answer; we only lose the ability to replay it.
            log.error("Could not save idempotent response for {}: {}", ticket.redisKey(), exception.getMessage());
        }
    }

    /** Step 2b: request failed (5xx / timeout / error) -> free the key so the client can retry. */
    public void release(Ticket ticket) {
        try {
            redisTemplate.delete(ticket.redisKey());
        } catch (RuntimeException exception) {
            log.error("Could not release idempotency key {} (it expires by itself): {}",
                    ticket.redisKey(), exception.getMessage());
        }
    }

    // ------------------------------------------------------------------ helpers

    private void validateKey(String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST, GatewayOutcome.IDEMPOTENCY_KEY_MISSING,
                    "This route requires an '" + IDEMPOTENCY_HEADER + "' header for POST requests");
        }
        if (idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST, GatewayOutcome.INVALID_REQUEST,
                    IDEMPOTENCY_HEADER + " must be at most " + MAX_KEY_LENGTH + " characters");
        }
    }

    private ProxyResponse toResponse(IdempotencyRecord saved) {
        HttpHeaders headers = new HttpHeaders();
        if (saved.getHeaders() != null) {
            saved.getHeaders().forEach(headers::addAll);
        }
        byte[] body = saved.getBodyBase64() == null ? new byte[0] : Base64.getDecoder().decode(saved.getBodyBase64());
        return new ProxyResponse(saved.getStatusCode(), headers, body);
    }

    private Map<String, List<String>> toMap(HttpHeaders headers) {
        Map<String, List<String>> map = new LinkedHashMap<>();
        headers.forEach((name, values) -> map.put(name, new ArrayList<>(values)));
        return map;
    }

    private String hash(String method, String path, String query, byte[] body) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update((method + " " + path + "?" + (query == null ? "" : query) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            digest.update(body);
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 not available", exception);   // never happens on a normal JVM
        }
    }
}
