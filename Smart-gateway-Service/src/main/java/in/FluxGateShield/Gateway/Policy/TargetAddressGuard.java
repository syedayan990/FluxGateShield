package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * SECURITY FIX (B8, SSRF) - second line of defence after API-Management's TargetUrlPolicy.
 * <p>
 * Before every forward the target host is resolved and each address is checked: loopback, private (RFC 1918),
 * link-local (incl. 169.254.169.254 cloud metadata), any-local, multicast, CGNAT, 0/8, 240/4 and IPv6
 * unique-local are refused, as are "localhost", *.localhost, *.local, *.internal and single-label (Docker service)
 * names. This also covers routes stored before the Management check existed and DNS records that change later.
 * The JDK caches lookups (networkaddress.cache.ttl, 30 s by default), so the check and the following connect
 * normally see the same address.
 * <p>
 * Allowlist: gateway.security.allowed-private-targets ("host" or "host:port", comma-separated, exact match).
 */
@Slf4j
@Component
public class TargetAddressGuard {

    private final Set<String> allowed;

    public TargetAddressGuard(@Value("${gateway.security.allowed-private-targets:}") String allowedTargets) {
        this.allowed = Arrays.stream(allowedTargets == null ? new String[0] : allowedTargets.split(","))
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** @throws GatewayPolicyException 502 TARGET_UNAVAILABLE when the target is not a public address. */
    public void check(GatewayRoute route, URI uri) {
        String host = uri.getHost().toLowerCase(Locale.ROOT);
        if (host.startsWith("[") && host.endsWith("]")) {
            host = host.substring(1, host.length() - 1);
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        int port = uri.getPort() != -1 ? uri.getPort() : ("https".equals(scheme) ? 443 : 80);
        if (allowed.contains(host) || allowed.contains(host + ":" + port)) {
            return;
        }
        if (isInternalName(host)) {
            throw blocked(route, host, "internal host name");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException exception) {
            return;   // unresolvable: the HTTP client fails with the normal 502 TARGET_UNAVAILABLE
        }
        for (InetAddress address : addresses) {
            if (isNonPublic(address)) {
                throw blocked(route, host, "non-public address " + address.getHostAddress());
            }
        }
    }

    static boolean isInternalName(String host) {
        boolean ipLiteral = host.contains(":") || host.matches("^[0-9.]+$");
        return host.equals("localhost") || host.endsWith(".localhost") || host.endsWith(".local")
                || host.endsWith(".internal") || (!ipLiteral && !host.contains("."));
    }

    static boolean isNonPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return true;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            int first = b[0] & 0xff;
            int second = b[1] & 0xff;
            return first == 0 || (first == 100 && second >= 64 && second <= 127) || first >= 240;
        }
        if (address instanceof Inet6Address) {
            return (b[0] & 0xfe) == 0xfc;
        }
        return false;
    }

    private static GatewayPolicyException blocked(GatewayRoute route, String host, String reason) {
        log.warn("Route {} (org {}): target host '{}' blocked ({})", route.getRouteId(), route.getOrganizationId(), host, reason);
        return new GatewayPolicyException(HttpStatus.BAD_GATEWAY, GatewayOutcome.TARGET_UNAVAILABLE,
                "The route's target address is not allowed");
    }
}
