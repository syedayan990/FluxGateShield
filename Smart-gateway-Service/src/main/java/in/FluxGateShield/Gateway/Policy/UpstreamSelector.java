package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * NEW - decides WHICH backend URL(s) a request goes to, in order of preference.
 * The first URL is tried first; the others are used by retry / when a circuit is open.
 * <pre>
 *   blueGreen set   -> only the ACTIVE colour (blueUrl or greenUrl). Switching = 100 % of traffic at once.
 *   canary set      -> canary first for weightPercent % of requests (or when the canary header matches),
 *                      the normal pool after it (so a failing canary falls back to the stable version)
 *   normal          -> pool = targetBaseUrl + loadBalancing.upstreams, ordered by the strategy:
 *                        ROUND_ROBIN  1,2,3,1,2,3 ...
 *                        RANDOM       random order
 *                        WEIGHTED     random, but a backend with weight 3 is chosen 3x as often as weight 1
 *                      backends marked DOWN by the health checker are moved out
 *                      (if ALL are down we still try them - a wrong health check must not cause an outage)
 * </pre>
 */
@Component
public class UpstreamSelector {

    private record Backend(String url, int weight) {
    }

    private final UpstreamHealthRegistry healthRegistry;
    private final Map<String, AtomicInteger> roundRobinCounters = new ConcurrentHashMap<>();

    public UpstreamSelector(UpstreamHealthRegistry healthRegistry) {
        this.healthRegistry = healthRegistry;
    }

    public List<String> candidates(GatewayRoute route, HttpServletRequest request) {
        RoutePolicies policies = route.policiesOrEmpty();

        if (policies.getBlueGreen() != null) {
            RoutePolicies.BlueGreen blueGreen = policies.getBlueGreen();
            return List.of("GREEN".equalsIgnoreCase(blueGreen.getActive()) ? blueGreen.getGreenUrl() : blueGreen.getBlueUrl());
        }

        List<Backend> ordered = order(route, pool(route));
        List<String> healthy = new ArrayList<>();
        for (Backend backend : ordered) {
            if (healthRegistry.isHealthy(backend.url())) {
                healthy.add(backend.url());
            }
        }
        if (healthy.isEmpty()) {
            ordered.forEach(backend -> healthy.add(backend.url()));
        }

        RoutePolicies.Canary canary = policies.getCanary();
        if (canary != null && goesToCanary(canary, request)) {
            List<String> withCanary = new ArrayList<>();
            withCanary.add(canary.getUrl());
            withCanary.addAll(healthy);
            return withCanary;
        }
        return healthy;
    }

    /** Every backend URL a route can send to (used by the health checker). */
    public List<String> allBackends(GatewayRoute route) {
        LinkedHashSet<String> urls = new LinkedHashSet<>();
        pool(route).forEach(backend -> urls.add(backend.url()));
        RoutePolicies policies = route.policiesOrEmpty();
        if (policies.getCanary() != null) {
            urls.add(policies.getCanary().getUrl());
        }
        if (policies.getBlueGreen() != null) {
            urls.add(policies.getBlueGreen().getBlueUrl());
            urls.add(policies.getBlueGreen().getGreenUrl());
        }
        return new ArrayList<>(urls);
    }

    // ------------------------------------------------------------------ helpers

    private static boolean goesToCanary(RoutePolicies.Canary canary, HttpServletRequest request) {
        if (canary.getHeaderName() != null && canary.getHeaderValue() != null
                && canary.getHeaderValue().equalsIgnoreCase(request.getHeader(canary.getHeaderName()))) {
            return true;   // testers can force the new version
        }
        int weight = canary.getWeightPercent() == null ? 0 : canary.getWeightPercent();
        return weight > 0 && ThreadLocalRandom.current().nextInt(100) < weight;
    }

    private static List<Backend> pool(GatewayRoute route) {
        List<Backend> pool = new ArrayList<>();
        pool.add(new Backend(route.getTargetBaseUrl(), 1));
        RoutePolicies.LoadBalancing loadBalancing = route.policiesOrEmpty().getLoadBalancing();
        if (loadBalancing != null && loadBalancing.getUpstreams() != null) {
            for (RoutePolicies.Upstream upstream : loadBalancing.getUpstreams()) {
                pool.add(new Backend(upstream.getUrl(),
                        upstream.getWeight() == null || upstream.getWeight() < 1 ? 1 : upstream.getWeight()));
            }
        }
        return pool;
    }

    private List<Backend> order(GatewayRoute route, List<Backend> pool) {
        if (pool.size() < 2) {
            return pool;
        }
        RoutePolicies.LoadBalancing loadBalancing = route.policiesOrEmpty().getLoadBalancing();
        String strategy = loadBalancing == null || loadBalancing.getStrategy() == null ? "ROUND_ROBIN" : loadBalancing.getStrategy();
        List<Backend> result = new ArrayList<>(pool);
        switch (strategy) {
            case "RANDOM" -> Collections.shuffle(result, ThreadLocalRandom.current());
            case "WEIGHTED" -> {
                List<Backend> weighted = new ArrayList<>();
                List<Backend> remaining = new ArrayList<>(pool);
                while (!remaining.isEmpty()) {          // weighted random order without repetition
                    int total = remaining.stream().mapToInt(Backend::weight).sum();
                    int pick = ThreadLocalRandom.current().nextInt(total);
                    for (int i = 0; i < remaining.size(); i++) {
                        pick -= remaining.get(i).weight();
                        if (pick < 0) {
                            weighted.add(remaining.remove(i));
                            break;
                        }
                    }
                }
                result = weighted;
            }
            default -> {                                // ROUND_ROBIN
                String key = route.getOrganizationId() + ":" + route.getRouteId();
                int start = Math.floorMod(roundRobinCounters.computeIfAbsent(key, k -> new AtomicInteger()).getAndIncrement(),
                        pool.size());
                Collections.rotate(result, -start);
            }
        }
        return result;
    }
}
