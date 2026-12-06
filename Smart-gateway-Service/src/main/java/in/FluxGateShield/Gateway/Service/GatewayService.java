package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.DTOs.ResponseDto.GatewayErrorResponse;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.AuthenticatedConsumer;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import in.FluxGateShield.Gateway.Model.GatewayExchange;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.ProxyResponse;
import in.FluxGateShield.Gateway.Model.QuotaResult;
import in.FluxGateShield.Gateway.Model.RateLimitResult;
import in.FluxGateShield.Gateway.Model.StreamingProxyResponse;
import in.FluxGateShield.Gateway.Policy.BodyTransformService;
import in.FluxGateShield.Gateway.Policy.BulkheadService;
import in.FluxGateShield.Gateway.Policy.CorsPolicyService;
import in.FluxGateShield.Gateway.Policy.GatewayMetrics;
import in.FluxGateShield.Gateway.Policy.IpFilterService;
import in.FluxGateShield.Gateway.Policy.ResponseCacheService;
import in.FluxGateShield.Gateway.Policy.TraceContext;
import in.FluxGateShield.Gateway.Policy.WafService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.servlet.mvc.method.annotation.StreamingResponseBody;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.Optional;
import java.util.UUID;

/**
 * The heart of the gateway: every client request goes through {@link #handle}.
 *
 * <pre>
 *  client ──► 1. find route (+ API version)  ──► 1a. IP allow/deny  ──► 1b. CORS preflight?
 *         ──► 2. method allowed?  ──► 2a. who is calling? (API key / JWT)
 *         ──► 3. route rate limit ──► 3a. plan quota of the consumer
 *         ──► 4. read body (per-route size limit) ──► 4a. WAF ──► 4b. response cache (GET)
 *         ──► 5. idempotency (POST) ──► 6. bulkhead (max parallel requests)
 *         ──► 7. request headers + request body transform
 *         ──► 8. send: load balancing / canary / blue-green + circuit breaker + retry   (or STREAM it)
 *         ──► 9. response body transform + response header rules + save for idempotency / cache
 *  client ◄── 10. respond (+ CORS headers, X-Trace-Id)
 *  and ALWAYS at the end: Prometheus metrics + a TrafficEvent to Kafka for the Analytics Service
 * </pre>
 *
 * Any step can stop the request by throwing {@link GatewayPolicyException};
 * {@link #handle} turns it into a JSON error. That keeps every step short.
 * <p>
 * Every NEW step (marked "NEW") is controlled by the route's policies. A route without policies
 * runs exactly the old pipeline: route -> method -> rate limit -> idempotency -> headers -> backend.
 */
@Slf4j
@Service
public class GatewayService {

    public static final String CORRELATION_HEADER = "X-Correlation-Id";
    /** NEW: header used for header-based API versioning (policies.apiVersion) */
    public static final String API_VERSION_HEADER = "X-API-Version";

    private final RouteRegistry routeRegistry;
    private final RateLimitingService rateLimitingService;
    private final IdempotencyService idempotencyService;
    private final HeaderRuleService headerRuleService;
    private final ProxyService proxyService;
    private final TrafficEventPublisher trafficEventPublisher;
    private final ConsumerAuthService consumerAuthService;
    private final QuotaService quotaService;
    private final IpFilterService ipFilterService;
    private final CorsPolicyService corsPolicyService;
    private final WafService wafService;
    private final ResponseCacheService responseCacheService;
    private final BodyTransformService bodyTransformService;
    private final BulkheadService bulkheadService;
    private final UpstreamCaller upstreamCaller;
    private final GatewayMetrics gatewayMetrics;
    private final ObjectMapper objectMapper;
    private final int maxRequestBodyBytes;

    public GatewayService(RouteRegistry routeRegistry,
                          RateLimitingService rateLimitingService,
                          IdempotencyService idempotencyService,
                          HeaderRuleService headerRuleService,
                          ProxyService proxyService,
                          TrafficEventPublisher trafficEventPublisher,
                          ConsumerAuthService consumerAuthService,
                          QuotaService quotaService,
                          IpFilterService ipFilterService,
                          CorsPolicyService corsPolicyService,
                          WafService wafService,
                          ResponseCacheService responseCacheService,
                          BodyTransformService bodyTransformService,
                          BulkheadService bulkheadService,
                          UpstreamCaller upstreamCaller,
                          GatewayMetrics gatewayMetrics,
                          ObjectMapper objectMapper,
                          @Value("${gateway.proxy.max-request-body-bytes:10485760}") int maxRequestBodyBytes) {
        this.routeRegistry = routeRegistry;
        this.rateLimitingService = rateLimitingService;
        this.idempotencyService = idempotencyService;
        this.headerRuleService = headerRuleService;
        this.proxyService = proxyService;
        this.trafficEventPublisher = trafficEventPublisher;
        this.consumerAuthService = consumerAuthService;
        this.quotaService = quotaService;
        this.ipFilterService = ipFilterService;
        this.corsPolicyService = corsPolicyService;
        this.wafService = wafService;
        this.responseCacheService = responseCacheService;
        this.bodyTransformService = bodyTransformService;
        this.bulkheadService = bulkheadService;
        this.upstreamCaller = upstreamCaller;
        this.gatewayMetrics = gatewayMetrics;
        this.objectMapper = objectMapper;
        this.maxRequestBodyBytes = maxRequestBodyBytes;
    }

    public ResponseEntity<?> handle(HttpServletRequest request) {
        GatewayExchange exchange = new GatewayExchange(
                correlationId(request), request.getMethod(), request.getRequestURI(), request.getRemoteAddr());
        exchange.setTraceId(TraceContext.traceId(request));

        ResponseEntity<?> response;
        try {
            response = process(request, exchange);
        } catch (GatewayPolicyException exception) {
            // expected "stop" decisions: 401, 403, 404, 405, 429, 502, 503, 504 ...
            exchange.setOutcome(exception.getOutcome());
            response = error(exception.getStatus(), exception.getOutcome(), exception.getMessage(),
                    exchange.getCorrelationId(), exception.getHeaders());
        } catch (RuntimeException exception) {
            // a real bug - log the full stack trace, give the client a clean 500
            log.error("Unexpected gateway error [{}] {} {}", exchange.getCorrelationId(),
                    exchange.getMethod(), exchange.getPath(), exception);
            exchange.setOutcome(GatewayOutcome.GATEWAY_ERROR);
            response = error(HttpStatus.INTERNAL_SERVER_ERROR, GatewayOutcome.GATEWAY_ERROR,
                    "Unexpected gateway error", exchange.getCorrelationId(), null);
        }

        response = finish(response, request, exchange);   // NEW: CORS + X-Trace-Id on EVERY answer (also errors)
        exchange.setStatusCode(response.getStatusCode().value());
        log.info("[{}] {} {} -> {} {} ({} ms)", exchange.getCorrelationId(), exchange.getMethod(),
                exchange.getPath(), exchange.getStatusCode(), exchange.getOutcome(), exchange.elapsedMillis());

        gatewayMetrics.record(exchange);           // NEW: Prometheus
        trafficEventPublisher.publish(exchange);   // never throws
        return response;
    }

    private ResponseEntity<?> process(HttpServletRequest request, GatewayExchange exchange) {
        String method = request.getMethod();

        // ---- STEP 1: which route does this path (and API version, NEW) belong to? ----
        CompiledRoute compiledRoute = routeRegistry.find(request.getRequestURI(), request.getHeader(API_VERSION_HEADER))
                .orElseThrow(() -> new GatewayPolicyException(HttpStatus.NOT_FOUND,
                        GatewayOutcome.ROUTE_NOT_FOUND, "No active route matches this path"));
        GatewayRoute route = compiledRoute.getGatewayRoute();
        RoutePolicies policies = route.policiesOrEmpty();
        exchange.setRoute(route);

        // ---- STEP 1a (NEW): IP allow / deny list ----
        ipFilterService.check(route, exchange.getClientIp());

        // ---- STEP 1b (NEW): browser CORS preflight - answered by the gateway, backend not called ----
        if (CorsPolicyService.isPreflight(request) && corsPolicyService.hasPolicy(route)) {
            HttpHeaders preflight = corsPolicyService.preflight(route, request);
            exchange.setOutcome(GatewayOutcome.CORS_PREFLIGHT);
            return ResponseEntity.noContent().headers(preflight).build();
        }

        // ---- STEP 2: is this HTTP method allowed on the route? ----
        if (route.getAllowedMethods() == null || !route.getAllowedMethods().contains(method)) {
            HttpHeaders allow = new HttpHeaders();
            if (route.getAllowedMethods() != null) {
                allow.set(HttpHeaders.ALLOW, String.join(", ", route.getAllowedMethods()));
            }
            throw new GatewayPolicyException(HttpStatus.METHOD_NOT_ALLOWED,
                    GatewayOutcome.METHOD_NOT_ALLOWED, "HTTP method is not allowed for this route", allow);
        }

        // ---- STEP 2a: who is calling? API key / JWT, depending on route.authMode ----
        // null on open routes (authMode NONE). Throws 401 / 403 otherwise.
        AuthenticatedConsumer consumer = consumerAuthService.authenticate(route, request);
        exchange.setConsumer(consumer);
        // rate limit bucket + idempotency / cache scope: per consumer when known, otherwise per client IP
        String callerIdentity = consumer != null ? "c" + consumer.consumerId() : "ip-" + exchange.getClientIp();

        // ---- STEP 3: rate limiting of this route ----
        RateLimitResult rateLimit = rateLimitingService.check(route, callerIdentity);
        HttpHeaders policyHeaders = rateLimitHeaders(rateLimit);
        if (!rateLimit.isAllowed()) {
            exchange.setRateLimited(true);
            policyHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(rateLimit.getRetryAfterSeconds()));
            throw new GatewayPolicyException(HttpStatus.TOO_MANY_REQUESTS,
                    GatewayOutcome.RATE_LIMITED, "Rate limit exceeded, try again later", policyHeaders);
        }

        // ---- STEP 3a: plan quota of the consumer (minute / day / month, over all its routes) ----
        if (consumer != null) {
            QuotaResult quota = quotaService.check(consumer);
            quota.writeHeaders(policyHeaders);
            if (!quota.allowed()) {
                exchange.setRateLimited(true);
                policyHeaders.set(HttpHeaders.RETRY_AFTER, String.valueOf(quota.retryAfterSeconds()));
                throw new GatewayPolicyException(HttpStatus.TOO_MANY_REQUESTS, GatewayOutcome.QUOTA_EXCEEDED,
                        "Quota of plan '" + quota.planName() + "' exceeded: " + quota.exceededLimit()
                                + " requests per " + quota.exceededWindow(), policyHeaders);
            }
        }

        // ---- STEP 4: read the body - NEW: a route may have a smaller limit than the gateway ----
        byte[] body = readBody(request, bodyLimit(policies));

        // ---- STEP 4a (NEW): web application firewall ----
        wafService.inspect(route, request, body);

        // ---- STEP 4b (NEW): response cache (GET only) ----
        boolean cacheable = responseCacheService.appliesTo(route, method);
        if (cacheable) {
            Optional<ProxyResponse> cached = responseCacheService.lookup(route, request, callerIdentity);
            if (cached.isPresent()) {
                exchange.setOutcome(GatewayOutcome.CACHE_HIT);
                HttpHeaders extra = copy(policyHeaders);
                extra.set(ResponseCacheService.CACHE_HEADER, "HIT");
                return toClient(cached.get(), extra, exchange.getCorrelationId());
            }
            policyHeaders.set(ResponseCacheService.CACHE_HEADER, "MISS");
        }

        // ---- STEP 5: idempotency (only POST on routes that enable it) ----
        IdempotencyService.Ticket ticket = null;
        if (idempotencyService.appliesTo(route, method)) {
            ticket = idempotencyService.begin(route,
                    request.getHeader(IdempotencyService.IDEMPOTENCY_HEADER),
                    method, request.getRequestURI(), request.getQueryString(), body, callerIdentity);

            if (ticket.isReplay()) {
                exchange.setIdempotentReplay(true);
                exchange.setOutcome(GatewayOutcome.IDEMPOTENT_REPLAY);
                HttpHeaders extra = copy(policyHeaders);
                extra.set(IdempotencyService.REPLAY_HEADER, "true");
                return toClient(ticket.replay(), extra, exchange.getCorrelationId());
            }
        }

        // ---- STEP 6 (NEW): bulkhead - limit parallel requests of this route ----
        BulkheadService.Permit permit = bulkheadService.acquire(route);
        boolean permitHandedToStream = false;
        try {
            // ---- STEP 7: request headers + request body transform ----
            HttpHeaders outgoing = proxyService.copyRequestHeaders(request);
            addConsumerHeaders(outgoing, consumer);
            outgoing.set(TraceContext.TRACEPARENT, TraceContext.childTraceparent(exchange.getTraceId()));   // NEW
            headerRuleService.apply(route, HeaderRuleService.REQUEST, outgoing);
            proxyService.addForwardingHeaders(outgoing, request, exchange.getClientIp(), exchange.getCorrelationId());
            byte[] outgoingBody = bodyTransformService.apply(policies.getRequestTransform(), body, outgoing,
                    route.getRouteId());                                                                       // NEW

            // ---- STEP 8a (NEW): streaming (SSE, downloads) - the body is never held in memory ----
            boolean streaming = policies.getStreaming() != null && policies.getStreaming().isEnabled() && ticket == null;
            if (streaming) {
                StreamingProxyResponse upstream = upstreamCaller.callStreaming(compiledRoute, request, outgoing, outgoingBody);
                headerRuleService.apply(route, HeaderRuleService.RESPONSE, upstream.headers());
                exchange.setOutcome(GatewayOutcome.fromTargetStatus(upstream.statusCode()));
                permitHandedToStream = true;   // the bulkhead slot is released when the stream ends
                return toClientStreaming(upstream, policyHeaders, exchange.getCorrelationId(), permit);
            }

            // ---- STEP 8: send (load balancing / canary / blue-green + circuit breaker + retry) ----
            ProxyResponse targetResponse = upstreamCaller.call(compiledRoute, request, outgoing, outgoingBody);

            // ---- STEP 9: response body transform (NEW) + response header rules ----
            targetResponse = new ProxyResponse(targetResponse.getStatusCode(), targetResponse.getHeaders(),
                    bodyTransformService.apply(policies.getResponseTransform(), targetResponse.getBody(),
                            targetResponse.getHeaders(), route.getRouteId()));
            headerRuleService.apply(route, HeaderRuleService.RESPONSE, targetResponse.getHeaders());

            // ---- STEP 9a: remember the answer for idempotent retries / for the cache (NEW) ----
            if (ticket != null) {
                idempotencyService.complete(ticket, targetResponse);
            }
            if (cacheable) {
                responseCacheService.store(route, request, callerIdentity, targetResponse);
            }

            // ---- STEP 10: send the backend's answer to the client ----
            exchange.setOutcome(GatewayOutcome.fromTargetStatus(targetResponse.getStatusCode()));
            return toClient(targetResponse, policyHeaders, exchange.getCorrelationId());
        } catch (RuntimeException exception) {
            if (ticket != null) {
                idempotencyService.release(ticket);   // let the client retry this key
            }
            throw exception;
        } finally {
            if (!permitHandedToStream) {
                permit.close();
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /**
     * Tell the backend who the caller is, and never pass on headers a client could fake.
     * A gateway API key is removed - the backend should never see (or log) the secret.
     * (On open routes X-API-Key is left alone: the backend may use its own keys.)
     */
    private static void addConsumerHeaders(HttpHeaders outgoing, AuthenticatedConsumer consumer) {
        outgoing.remove("X-Consumer-Id");
        outgoing.remove("X-Consumer-Name");
        outgoing.remove("X-Consumer-Plan");
        if (consumer != null && "API_KEY".equals(consumer.authMethod())) {
            outgoing.remove(ConsumerAuthService.API_KEY_HEADER);
        }
        if (consumer != null) {
            outgoing.set("X-Consumer-Id", String.valueOf(consumer.consumerId()));
            outgoing.set("X-Consumer-Name", consumer.name());
            if (consumer.planName() != null) {
                outgoing.set("X-Consumer-Plan", consumer.planName());
            }
        }
    }

    /** NEW: added to every response once the route is known: CORS headers and the trace id. */
    private ResponseEntity<?> finish(ResponseEntity<?> response, HttpServletRequest request, GatewayExchange exchange) {
        HttpHeaders headers = copy(response.getHeaders());
        if (exchange.getRoute() != null && exchange.getOutcome() != GatewayOutcome.CORS_PREFLIGHT) {
            corsPolicyService.applyToResponse(exchange.getRoute(), request, headers);
        }
        headers.set(TraceContext.TRACE_ID_HEADER, exchange.getTraceId());
        return ResponseEntity.status(response.getStatusCode()).headers(headers).body(response.getBody());
    }

    private ResponseEntity<byte[]> toClient(ProxyResponse targetResponse, HttpHeaders extraHeaders, String correlationId) {
        HttpHeaders headers = copy(targetResponse.getHeaders());
        extraHeaders.forEach(headers::addAll);
        headers.set(CORRELATION_HEADER, correlationId);
        return ResponseEntity.status(targetResponse.getStatusCode())
                .headers(headers)
                .body(targetResponse.getBody());
    }

    /** NEW: copies the backend stream to the client chunk by chunk, flushing after each chunk (SSE needs that). */
    private ResponseEntity<StreamingResponseBody> toClientStreaming(StreamingProxyResponse upstream, HttpHeaders extraHeaders,
                                                                    String correlationId, BulkheadService.Permit permit) {
        HttpHeaders headers = copy(upstream.headers());
        extraHeaders.forEach(headers::addAll);
        headers.set(CORRELATION_HEADER, correlationId);
        StreamingResponseBody body = output -> {
            try (InputStream input = upstream.body(); permit) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    output.write(buffer, 0, read);
                    output.flush();
                }
            }
        };
        return ResponseEntity.status(upstream.statusCode()).headers(headers).body(body);
    }

    /** NEW: route limit (policies.limits.maxRequestBodyBytes) if it is smaller than the gateway-wide one. */
    private int bodyLimit(RoutePolicies policies) {
        if (policies.getLimits() != null && policies.getLimits().getMaxRequestBodyBytes() != null) {
            return Math.min(maxRequestBodyBytes, policies.getLimits().getMaxRequestBodyBytes());
        }
        return maxRequestBodyBytes;
    }

    private byte[] readBody(HttpServletRequest request, int limit) {
        try (InputStream input = request.getInputStream()) {
            byte[] body = input.readNBytes(limit + 1);
            if (body.length > limit) {
                throw new GatewayPolicyException(HttpStatus.CONTENT_TOO_LARGE,
                        GatewayOutcome.PAYLOAD_TOO_LARGE,
                        "Request body is larger than " + limit + " bytes");
            }
            return body;
        } catch (IOException exception) {
            throw new GatewayPolicyException(HttpStatus.BAD_REQUEST, GatewayOutcome.INVALID_REQUEST,
                    "Could not read the request body");
        }
    }

    /** Re-use the caller's correlation id (so one id follows the request across services) or create one. */
    private String correlationId(HttpServletRequest request) {
        String correlationId = request.getHeader(CORRELATION_HEADER);
        if (correlationId == null || correlationId.isBlank() || correlationId.length() > 100) {
            return UUID.randomUUID().toString();
        }
        return correlationId.trim();
    }

    private ResponseEntity<byte[]> error(HttpStatus status,
                                         GatewayOutcome outcome,
                                         String message,
                                         String correlationId,
                                         HttpHeaders additionalHeaders) {
        GatewayErrorResponse body = new GatewayErrorResponse(
                status.value(), outcome.name(), message, correlationId, LocalDateTime.now());
        HttpHeaders headers = additionalHeaders == null ? new HttpHeaders() : copy(additionalHeaders);
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(CORRELATION_HEADER, correlationId);
        return ResponseEntity.status(status)
                .headers(headers)
                .body(objectMapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    }

    /** Independent copy, so changing it never changes the original headers. */
    private static HttpHeaders copy(HttpHeaders source) {
        HttpHeaders target = new HttpHeaders();
        source.forEach(target::addAll);
        return target;
    }

    private HttpHeaders rateLimitHeaders(RateLimitResult result) {
        HttpHeaders headers = new HttpHeaders();
        if (result.getLimit() > 0) {
            headers.set("X-RateLimit-Limit", String.valueOf(result.getLimit()));
            headers.set("X-RateLimit-Remaining", String.valueOf(result.getRemaining()));
        }
        return headers;
    }
}
