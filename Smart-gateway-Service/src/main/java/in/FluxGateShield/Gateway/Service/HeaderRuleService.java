package in.FluxGateShield.Gateway.Service;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.HeaderRule;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Service;

import java.util.Locale;
import java.util.Set;

/**
 * Applies the header rules a tenant configured on a route.
 * <pre>
 *   direction = REQUEST   -> applied before the request is sent to the backend
 *   direction = RESPONSE  -> applied before the answer is sent back to the client
 *
 *   action = ADD          -> set the header (replaces an existing value)
 *   action = REMOVE       -> delete the header
 * </pre>
 * Example: REQUEST / ADD / X-Source = gateway
 *          RESPONSE / REMOVE / Server       (hide which web server the backend uses)
 */
@Slf4j
@Service
public class HeaderRuleService {

    public static final String REQUEST = "REQUEST";
    public static final String RESPONSE = "RESPONSE";

    /**
     * Headers a tenant is NOT allowed to touch, because the gateway itself
     * depends on them for routing, tracing and HTTP correctness.
     */
    private static final Set<String> PROTECTED_HEADERS = Set.of(
            "host", "content-length", "transfer-encoding", "connection",
            "x-correlation-id", "x-forwarded-for", "x-forwarded-host", "x-forwarded-proto");

    public void apply(GatewayRoute route, String direction, HttpHeaders headers) {
        if (route.getHeaderRules() == null) {
            return;
        }

        for (HeaderRule rule : route.getHeaderRules()) {
            if (!direction.equalsIgnoreCase(rule.getDirection())) {
                continue;
            }
            String name = rule.getHeaderName();
            if (name == null || name.isBlank()
                    || PROTECTED_HEADERS.contains(name.toLowerCase(Locale.ROOT))) {
                log.warn("Route {}: ignoring header rule on protected/empty header '{}'",
                        route.getRouteId(), name);
                continue;
            }

            String action = rule.getAction() == null ? "" : rule.getAction().toUpperCase(Locale.ROOT);
            switch (action) {
                case "ADD", "SET" -> headers.set(name,
                        rule.getHeaderValue() == null ? "" : rule.getHeaderValue());
                case "REMOVE" -> headers.remove(name);
                default -> log.warn("Route {}: unknown header rule action '{}'",
                        route.getRouteId(), rule.getAction());
            }
        }
    }
}
