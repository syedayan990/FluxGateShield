package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Model.CompiledRoute;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.server.PathContainer;
import org.springframework.stereotype.Service;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;

/**
 * In-memory table of all ACTIVE routes, loaded from the API Management Service.
 * <p>
 * Why "compiled"? Parsing a path pattern like "/acme/orders/**" is slow-ish, so we
 * parse every pattern ONCE when the configuration changes, and only do fast
 * matching on each request.
 * <p>
 * Thread safety: requests read the list while Kafka may replace it. We never
 * modify the list; we build a NEW list and swap it in one atomic step.
 */
@Slf4j
@Service
public class RouteRegistry {

    private static final String CATCH_ALL_SUFFIX = "/**";

    private final PathPatternParser parser = new PathPatternParser();

    private final AtomicReference<List<CompiledRoute>> routes =
            new AtomicReference<>(Collections.emptyList());

    /** Replaces the whole route table with a fresh one. */
    public void replaceAll(List<GatewayRoute> gatewayRoutes) {
        List<CompiledRoute> compiledRoutes = new ArrayList<>();

        if (gatewayRoutes != null) {
            for (GatewayRoute gatewayRoute : gatewayRoutes) {
                try {
                    PathPattern pathPattern = parser.parse(gatewayRoute.getPathPattern());
                    compiledRoutes.add(new CompiledRoute(
                            gatewayRoute,
                            pathPattern,
                            sourcePrefix(gatewayRoute.getPathPattern())));
                } catch (RuntimeException exception) {
                    // One broken pattern must not take down all other routes.
                    log.error("Skipping route {} because its path pattern '{}' is invalid: {}",
                            gatewayRoute.getRouteId(), gatewayRoute.getPathPattern(), exception.getMessage());
                }
            }
        }

        // Most specific pattern first: "/acme/orders/{id}" must win over "/acme/**"
        compiledRoutes.sort((first, second) -> PathPattern.SPECIFICITY_COMPARATOR
                .compare(first.getPathPattern(), second.getPathPattern()));

        routes.set(Collections.unmodifiableList(compiledRoutes));
        log.info("Route registry updated: {} active route(s)", compiledRoutes.size());
    }

    /** Finds the best matching route for the incoming request path. */
    public Optional<CompiledRoute> find(String requestPath) {
        PathContainer path = PathContainer.parsePath(requestPath);

        for (CompiledRoute route : routes.get()) {
            if (route.getPathPattern().matches(path)) {
                return Optional.of(route);
            }
        }
        return Optional.empty();
    }

    /**
     * NEW - header-based API versioning (policies.apiVersion).
     * <pre>
     *   two routes, same path /acme/orders/**:  A (apiVersion = null)   B (apiVersion = "v2")
     *   request with "X-API-Version: v2"  -> B
     *   request without the header        -> A (the default version)
     *   request with "X-API-Version: v9"  -> A (unknown version falls back to the default)
     * </pre>
     * Without any versioned route this returns exactly what {@link #find(String)} returns.
     */
    public Optional<CompiledRoute> find(String requestPath, String requestedVersion) {
        PathContainer path = PathContainer.parsePath(requestPath);
        CompiledRoute fallback = null;
        for (CompiledRoute route : routes.get()) {
            if (!route.getPathPattern().matches(path)) {
                continue;
            }
            String version = route.getGatewayRoute().policiesOrEmpty().getApiVersion();
            if (version == null) {
                if (requestedVersion == null) {
                    return Optional.of(route);          // no version asked, unversioned route: done
                }
                if (fallback == null) {
                    fallback = route;
                }
            } else if (version.equalsIgnoreCase(requestedVersion)) {
                return Optional.of(route);              // exact version match always wins
            }
        }
        return Optional.ofNullable(fallback);
    }

    /** NEW - all routes (used by the upstream health checker). */
    public List<CompiledRoute> all() {
        return routes.get();
    }

    public int size() {
        return routes.get().size();
    }

    /**
     * The fixed part of the pattern that is removed before forwarding.
     * <pre>
     *   "/acme/orders/**"  -> "/acme/orders"
     *   "/**"              -> ""
     *   "/acme/health"     -> "/acme/health"   (exact route, nothing extra is appended)
     * </pre>
     * BUG FIX: the old code used equalsIgnoreCase("/**"), so only the pattern "/**"
     * itself was handled and "/acme/orders/**" was never shortened.
     */
    private String sourcePrefix(String pathPattern) {
        if (pathPattern.endsWith(CATCH_ALL_SUFFIX)) {
            return pathPattern.substring(0, pathPattern.length() - CATCH_ALL_SUFFIX.length());
        }
        return pathPattern;
    }
}
