package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Model.ProxyResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.http.HttpHeaders;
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
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * NEW - policies.cache: GET responses are kept in Redis for ttlSeconds (shared by all gateway instances).
 * <pre>
 *   cached:      only GET, only status 200, body &lt;= gateway.cache.max-body-bytes,
 *                NOT when the backend says Cache-Control: no-store / private, NOT with Set-Cookie
 *   cache key:   organization + route + caller + path + query + Accept + X-API-Version
 *                caller = consumer id on authenticated routes -> consumer A never sees consumer B's data
 *   client sees: X-Cache: HIT (from Redis, backend not called) or MISS
 * </pre>
 * Redis problems never fail a request: the cache is simply skipped (fail OPEN - it is only an optimisation).
 */
@Slf4j
@Service
public class ResponseCacheService {

    public static final String CACHE_HEADER = "X-Cache";

    /** What is stored in Redis (JSON). */
    public record CachedResponse(int statusCode, Map<String, List<String>> headers, String bodyBase64) {
    }

    private final StringRedisTemplate redisTemplate;
    private final ObjectMapper objectMapper;
    private final int maxBodyBytes;

    public ResponseCacheService(StringRedisTemplate redisTemplate, ObjectMapper objectMapper,
                                @Value("${gateway.cache.max-body-bytes:1048576}") int maxBodyBytes) {
        this.redisTemplate = redisTemplate;
        this.objectMapper = objectMapper;
        this.maxBodyBytes = maxBodyBytes;
    }

    public boolean appliesTo(GatewayRoute route, String method) {
        RoutePolicies.Cache cache = route.policiesOrEmpty().getCache();
        return cache != null && cache.getTtlSeconds() != null && cache.getTtlSeconds() > 0 && "GET".equalsIgnoreCase(method);
    }

    public Optional<ProxyResponse> lookup(GatewayRoute route, HttpServletRequest request, String callerIdentity) {
        try {
            String json = redisTemplate.opsForValue().get(key(route, request, callerIdentity));
            if (json == null) {
                return Optional.empty();
            }
            CachedResponse cached = objectMapper.readValue(json, CachedResponse.class);
            HttpHeaders headers = new HttpHeaders();
            if (cached.headers() != null) {
                cached.headers().forEach(headers::addAll);
            }
            return Optional.of(new ProxyResponse(cached.statusCode(), headers, Base64.getDecoder().decode(cached.bodyBase64())));
        } catch (RuntimeException exception) {
            log.warn("Response cache read failed for route {}: {}", route.getRouteId(), exception.getMessage());
            return Optional.empty();
        }
    }

    public void store(GatewayRoute route, HttpServletRequest request, String callerIdentity, ProxyResponse response) {
        if (!cacheable(response)) {
            return;
        }
        try {
            Map<String, List<String>> headers = new LinkedHashMap<>();
            response.getHeaders().forEach((name, values) -> headers.put(name, new ArrayList<>(values)));
            CachedResponse cached = new CachedResponse(response.getStatusCode(), headers,
                    Base64.getEncoder().encodeToString(response.getBody() == null ? new byte[0] : response.getBody()));
            redisTemplate.opsForValue().set(key(route, request, callerIdentity), objectMapper.writeValueAsString(cached),
                    Duration.ofSeconds(route.policiesOrEmpty().getCache().getTtlSeconds()));
        } catch (RuntimeException exception) {
            log.warn("Response cache write failed for route {}: {}", route.getRouteId(), exception.getMessage());
        }
    }

    private boolean cacheable(ProxyResponse response) {
        if (response.getStatusCode() != 200 || response.getBody() == null || response.getBody().length > maxBodyBytes) {
            return false;
        }
        List<String> cacheControlValues = response.getHeaders().get(HttpHeaders.CACHE_CONTROL);
        String cacheControl = cacheControlValues == null ? "" : String.join(",", cacheControlValues).toLowerCase(Locale.ROOT);
        return !cacheControl.contains("no-store") && !cacheControl.contains("private")
                && response.getHeaders().getFirst(HttpHeaders.SET_COOKIE) == null;
    }

    private static String key(GatewayRoute route, HttpServletRequest request, String callerIdentity) {
        String variant = request.getRequestURI() + "?" + (request.getQueryString() == null ? "" : request.getQueryString())
                + "|" + nullToEmpty(request.getHeader(HttpHeaders.ACCEPT))
                + "|" + nullToEmpty(request.getHeader("X-API-Version"));
        return "gateway:cache:" + route.getOrganizationId() + ":" + route.getRouteId() + ":"
                + callerIdentity.replace(':', '_') + ":" + sha256(variant);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
