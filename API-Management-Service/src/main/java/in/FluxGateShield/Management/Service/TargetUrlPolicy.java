package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Exception.ApiException;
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
 * SECURITY FIX (B8, SSRF): a tenant must not be able to point a route (or a JWKS / load-balancing / canary /
 * blue-green URL) at internal infrastructure, e.g. http://api-management:8081, http://redis:6379,
 * http://169.254.169.254 (cloud metadata) or http://localhost. Verified live before the fix: a route to
 * api-management exposed its /actuator/prometheus to the internet through the gateway.
 * <p>
 * Rejected: loopback, private (RFC 1918), link-local (incl. 169.254.169.254), any-local, multicast, CGNAT
 * (100.64/10), 0/8, 240/4, IPv6 unique-local (fc00::/7) - checked on EVERY address the host name resolves to -
 * plus the names "localhost", *.localhost, *.local, *.internal and single-label names (Docker service names).
 * <p>
 * Allowlist (local development, e.g. HTTPBin): fluxgateshield.routes.allowed-private-targets =
 * comma-separated "host" or "host:port" entries, compared exactly (case-insensitive). Empty by default.
 * The gateway repeats the check before every forward (DNS can change after this validation).
 */
@Component
public class TargetUrlPolicy {

    private final Set<String> allowed;

    public TargetUrlPolicy(@Value("${fluxgateshield.routes.allowed-private-targets:}") String allowedTargets) {
        this.allowed = Arrays.stream(allowedTargets == null ? new String[0] : allowedTargets.split(","))
                .map(value -> value.trim().toLowerCase(Locale.ROOT))
                .filter(value -> !value.isEmpty())
                .collect(Collectors.toUnmodifiableSet());
    }

    /** @throws ApiException 400 when the URL is not http(s) or points to a non-public address. */
    public void check(String field, String url) {
        URI uri;
        try {
            uri = URI.create(url == null ? "" : url.trim());
        } catch (IllegalArgumentException exception) {
            throw reject(field, "must be a valid http or https URL");
        }
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if ((!"http".equals(scheme) && !"https".equals(scheme)) || uri.getHost() == null) {
            throw reject(field, "must be a valid http or https URL");
        }
        if (uri.getUserInfo() != null) {
            throw reject(field, "must not contain user credentials");
        }
        String host = stripBrackets(uri.getHost().toLowerCase(Locale.ROOT));
        int port = uri.getPort() != -1 ? uri.getPort() : ("https".equals(scheme) ? 443 : 80);
        if (allowed.contains(host) || allowed.contains(host + ":" + port)) {
            return;
        }
        if (isInternalName(host)) {
            throw reject(field, "must not point to an internal host name (" + host + ")");
        }
        InetAddress[] addresses;
        try {
            addresses = InetAddress.getAllByName(host);
        } catch (UnknownHostException exception) {
            throw reject(field, "host '" + host + "' can not be resolved");
        }
        for (InetAddress address : addresses) {
            if (isNonPublic(address)) {
                throw reject(field, "must not point to a private, loopback or link-local address");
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
            return first == 0                                  // 0.0.0.0/8
                    || (first == 100 && second >= 64 && second <= 127)   // 100.64.0.0/10 CGNAT
                    || first >= 240;                           // 240.0.0.0/4 reserved + broadcast
        }
        if (address instanceof Inet6Address) {
            return (b[0] & 0xfe) == 0xfc;                      // fc00::/7 unique local
        }
        return false;
    }

    private static String stripBrackets(String host) {
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static ApiException reject(String field, String reason) {
        return new ApiException(HttpStatus.BAD_REQUEST, field + " " + reason);
    }
}
