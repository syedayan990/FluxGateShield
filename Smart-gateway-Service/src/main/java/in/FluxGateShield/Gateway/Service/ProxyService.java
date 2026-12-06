package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import in.FluxGateShield.Gateway.Model.ProxyResponse;
import in.FluxGateShield.Gateway.Model.StreamingProxyResponse;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.io.InputStream;
import java.net.ConnectException;
import in.FluxGateShield.Gateway.Policy.TargetAddressGuard;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;

/**
 * Forwards a request to the backend ("target") service and returns its answer.
 * <p>
 * Uses Java's built-in java.net.http.HttpClient: no extra library, supports
 * per-request timeouts, and one shared client re-uses TCP connections.
 * <p>
 * CHANGED:
 * <ul>
 *   <li>the HttpClient now comes from UpstreamHttpClientConfig (shared, optional HTTPS / mTLS bundle)</li>
 *   <li>forward(..., baseUrl): the caller chooses WHICH backend (load balancing, canary, blue-green)</li>
 *   <li>forwardStreaming(...): body is not read into memory (SSE, downloads)</li>
 * </ul>
 * The old forward(compiledRoute, request, headers, body) still exists and uses route.targetBaseUrl.
 */
@Slf4j
@Service
public class ProxyService {

    /**
     * Hop-by-hop headers describe ONE network connection (client -> gateway),
     * not the request itself, so they must never be copied to the next hop.
     * The JDK HttpClient also refuses to let us set some of them (host, content-length...).
     */
    private static final Set<String> NOT_FORWARDED_HEADERS = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailer", "transfer-encoding", "upgrade",
            "host", "content-length", "expect", "date", "from", "via", "warning",
            "http2-settings");

    private final HttpClient httpClient;
    private final int defaultTimeoutMs;
    private final TargetAddressGuard targetAddressGuard;   // SECURITY FIX (B8, SSRF)

    public ProxyService(HttpClient upstreamHttpClient,
                        @Value("${gateway.proxy.default-response-timeout-ms:10000}") int defaultTimeoutMs,
                        TargetAddressGuard targetAddressGuard) {
        this.httpClient = upstreamHttpClient;
        this.defaultTimeoutMs = defaultTimeoutMs;
        this.targetAddressGuard = targetAddressGuard;
    }

    /** Copies the client's headers that are safe to send to the backend. */
    public HttpHeaders copyRequestHeaders(HttpServletRequest request) {
        HttpHeaders headers = new HttpHeaders();
        for (String name : Collections.list(request.getHeaderNames())) {
            if (isForwardable(name)) {
                headers.addAll(name, Collections.list(request.getHeaders(name)));
            }
        }
        return headers;
    }

    /** Standard headers that tell the backend who the real client was. */
    public void addForwardingHeaders(HttpHeaders headers, HttpServletRequest request,
                                     String clientIp, String correlationId) {
        String existingForwardedFor = request.getHeader("X-Forwarded-For");
        headers.set("X-Forwarded-For", existingForwardedFor == null || existingForwardedFor.isBlank()
                ? clientIp
                : existingForwardedFor + ", " + clientIp);
        headers.set("X-Forwarded-Proto", request.getScheme());
        if (request.getHeader(HttpHeaders.HOST) != null) {
            headers.set("X-Forwarded-Host", request.getHeader(HttpHeaders.HOST));
        }
        headers.set(GatewayService.CORRELATION_HEADER, correlationId);
    }

    /** Old behaviour: always the route's own targetBaseUrl. */
    public ProxyResponse forward(CompiledRoute compiledRoute,
                                 HttpServletRequest request,
                                 HttpHeaders outgoingHeaders,
                                 byte[] body) {
        return forward(compiledRoute, request, outgoingHeaders, body, compiledRoute.getGatewayRoute().getTargetBaseUrl());
    }

    /** NEW: same, but to the backend chosen by the caller (load balancing / canary / blue-green). */
    public ProxyResponse forward(CompiledRoute compiledRoute,
                                 HttpServletRequest request,
                                 HttpHeaders outgoingHeaders,
                                 byte[] body,
                                 String baseUrl) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        String targetUrl = targetUrl(compiledRoute, request, baseUrl);
        HttpRequest targetRequest = buildRequest(route, request.getMethod(), targetUrl, outgoingHeaders, body);
        log.debug("Forwarding {} {} -> {}", request.getMethod(), request.getRequestURI(), targetUrl);
        HttpResponse<byte[]> response = send(route, targetUrl, targetRequest, HttpResponse.BodyHandlers.ofByteArray());
        return new ProxyResponse(response.statusCode(), copyResponseHeaders(response), response.body());
    }

    /** NEW: the response body stays an open stream (policies.streaming). The timeout covers the response HEADERS. */
    public StreamingProxyResponse forwardStreaming(CompiledRoute compiledRoute,
                                                   HttpServletRequest request,
                                                   HttpHeaders outgoingHeaders,
                                                   byte[] body,
                                                   String baseUrl) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        String targetUrl = targetUrl(compiledRoute, request, baseUrl);
        HttpRequest targetRequest = buildRequest(route, request.getMethod(), targetUrl, outgoingHeaders, body);
        log.debug("Streaming {} {} -> {}", request.getMethod(), request.getRequestURI(), targetUrl);
        HttpResponse<InputStream> response = send(route, targetUrl, targetRequest, HttpResponse.BodyHandlers.ofInputStream());
        return new StreamingProxyResponse(response.statusCode(), copyResponseHeaders(response), response.body());
    }

    // ------------------------------------------------------------------ internals

    private String targetUrl(CompiledRoute compiledRoute, HttpServletRequest request, String baseUrl) {
        GatewayRoute route = compiledRoute.getGatewayRoute();
        return TargetUrlBuilder.build(
                baseUrl,
                route.getTargetPathPrefix(),
                compiledRoute.getSourcePathPrefix(),
                request.getRequestURI(),
                request.getQueryString());
    }

    /** Sends the request and turns network problems into 502 / 504 (same rules as before). */
    private <T> HttpResponse<T> send(GatewayRoute route, String targetUrl, HttpRequest targetRequest,
                                     HttpResponse.BodyHandler<T> bodyHandler) {
        try {
            return httpClient.send(targetRequest, bodyHandler);
        } catch (HttpConnectTimeoutException exception) {
            // could not even open a connection -> backend is down / unreachable
            throw unavailable(route, targetUrl, exception);
        } catch (HttpTimeoutException exception) {
            log.warn("Route {}: backend did not answer within {} ms ({})",
                    route.getRouteId(), timeoutMs(route), targetUrl);
            throw new GatewayPolicyException(HttpStatus.GATEWAY_TIMEOUT, GatewayOutcome.TARGET_TIMEOUT,
                    "The upstream service did not respond in time");
        } catch (ConnectException exception) {
            throw unavailable(route, targetUrl, exception);
        } catch (IOException exception) {
            throw unavailable(route, targetUrl, exception);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw unavailable(route, targetUrl, exception);
        }
    }

    private HttpRequest buildRequest(GatewayRoute route, String method, String targetUrl,
                                     HttpHeaders headers, byte[] body) {
        final HttpRequest.Builder builder = HttpRequest.newBuilder(toUri(route, targetUrl));
        HttpRequest.BodyPublisher publisher = body.length == 0
                ? HttpRequest.BodyPublishers.noBody()
                : HttpRequest.BodyPublishers.ofByteArray(body);
        builder.timeout(Duration.ofMillis(timeoutMs(route)))
                .method(method, publisher);
        headers.forEach((name, values) -> {
            if (isForwardable(name)) {
                for (String value : values) {
                    if (value != null) {
                        builder.header(name, value);
                    }
                }
            }
        });
        return builder.build();
    }

    private URI toUri(GatewayRoute route, String targetUrl) {
        try {
            URI uri = URI.create(targetUrl);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException("missing scheme or host");
            }
            targetAddressGuard.check(route, uri);   // SECURITY FIX (B8, SSRF): refuse non-public targets
            return uri;
        } catch (IllegalArgumentException exception) {
            log.error("Route {} has an invalid target URL '{}': {}",
                    route.getRouteId(), targetUrl, exception.getMessage());
            throw new GatewayPolicyException(HttpStatus.BAD_GATEWAY, GatewayOutcome.TARGET_UNAVAILABLE,
                    "The route's target URL is invalid");
        }
    }

    private HttpHeaders copyResponseHeaders(HttpResponse<?> response) {
        HttpHeaders headers = new HttpHeaders();
        response.headers().map().forEach((name, values) -> {
            if (!name.startsWith(":") && isForwardable(name)) {
                headers.addAll(name, values);
            }
        });
        return headers;
    }

    private boolean isForwardable(String headerName) {
        return !NOT_FORWARDED_HEADERS.contains(headerName.toLowerCase(Locale.ROOT));
    }

    private long timeoutMs(GatewayRoute route) {
        Integer configured = route.getResponseTimeoutMs();
        return configured == null || configured <= 0 ? defaultTimeoutMs : configured;
    }

    private GatewayPolicyException unavailable(GatewayRoute route, String targetUrl, Exception cause) {
        log.warn("Route {}: backend {} is unavailable: {}", route.getRouteId(), targetUrl, cause.toString());
        return new GatewayPolicyException(HttpStatus.BAD_GATEWAY, GatewayOutcome.TARGET_UNAVAILABLE,
                "The upstream service is unavailable");
    }
}
