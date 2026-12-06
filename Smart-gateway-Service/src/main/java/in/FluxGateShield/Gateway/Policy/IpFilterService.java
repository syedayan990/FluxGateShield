package in.FluxGateShield.Gateway.Policy;

import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import in.FluxGateShield.Gateway.DTOs.RoutePolicies;
import in.FluxGateShield.Gateway.Exception.GatewayPolicyException;
import in.FluxGateShield.Gateway.Model.GatewayOutcome;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * NEW - policies.ipFilter: allow / deny lists of IP networks (CIDR) per route.
 * <pre>
 *   1. client IP in "deny"             -> 403 IP_BLOCKED
 *   2. "allow" not empty and IP not in -> 403 IP_BLOCKED
 *   3. otherwise                       -> continue
 * </pre>
 * Works for IPv4 and IPv6. Parsed ranges are cached, so a request only compares bytes.
 */
@Slf4j
@Service
public class IpFilterService {

    /** "10.0.0.0/8" -> parsed range (the same strings come again with every request) */
    private final Map<String, Cidr> cache = new ConcurrentHashMap<>();

    public void check(GatewayRoute route, String clientIp) {
        RoutePolicies.IpFilter filter = route.policiesOrEmpty().getIpFilter();
        if (filter == null) {
            return;
        }
        InetAddress client = parseLiteral(clientIp);
        if (client == null) {
            throw blocked();   // cannot even read the address -> fail closed
        }
        if (matchesAny(filter.getDeny(), client)) {
            throw blocked();
        }
        if (filter.getAllow() != null && !filter.getAllow().isEmpty() && !matchesAny(filter.getAllow(), client)) {
            throw blocked();
        }
    }

    private boolean matchesAny(List<String> ranges, InetAddress client) {
        if (ranges == null) {
            return false;
        }
        for (String range : ranges) {
            Cidr cidr = cache.computeIfAbsent(range.trim(), Cidr::parse);
            if (cidr != null && cidr.contains(client)) {
                return true;
            }
        }
        return false;
    }

    private static GatewayPolicyException blocked() {
        return new GatewayPolicyException(HttpStatus.FORBIDDEN, GatewayOutcome.IP_BLOCKED,
                "Your IP address is not allowed to call this API");
    }

    /** Parses an IP literal WITHOUT a DNS lookup (returns null for anything that is not an IP). */
    static InetAddress parseLiteral(String value) {
        if (value == null) {
            return null;
        }
        boolean ipv4 = value.matches("^\\d{1,3}(\\.\\d{1,3}){3}$");
        boolean ipv6 = value.contains(":") && value.matches("^[0-9a-fA-F:.]+(%[\\w.]+)?$");
        if (!ipv4 && !ipv6) {
            return null;   // never resolve host names here
        }
        try {
            return InetAddress.getByName(value);
        } catch (UnknownHostException exception) {
            return null;
        }
    }

    /** One IP network, e.g. 192.168.0.0/16. A single IP = /32 (IPv4) or /128 (IPv6). */
    record Cidr(byte[] network, int prefixBits) {

        static Cidr parse(String text) {
            String[] parts = text.split("/");
            InetAddress address = parseLiteral(parts[0]);
            if (address == null) {
                return null;   // validated in Management already, never happens in practice
            }
            byte[] bytes = address.getAddress();
            try {
                int bits = parts.length > 1 ? Integer.parseInt(parts[1].trim()) : bytes.length * 8;
                return bits < 0 || bits > bytes.length * 8 ? null : new Cidr(bytes, bits);
            } catch (NumberFormatException exception) {
                return null;
            }
        }

        boolean contains(InetAddress candidate) {
            byte[] other = candidate.getAddress();
            if (other.length != network.length) {
                return false;   // IPv4 rule never matches an IPv6 client and the other way round
            }
            int fullBytes = prefixBits / 8;
            for (int i = 0; i < fullBytes; i++) {
                if (other[i] != network[i]) {
                    return false;
                }
            }
            int restBits = prefixBits % 8;
            if (restBits == 0) {
                return true;
            }
            int mask = (0xFF << (8 - restBits)) & 0xFF;
            return (other[fullBytes] & mask) == (network[fullBytes] & mask);
        }
    }
}
