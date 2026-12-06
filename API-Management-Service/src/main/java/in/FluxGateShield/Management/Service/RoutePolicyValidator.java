package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;
import in.FluxGateShield.Management.Exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.URI;
import java.net.UnknownHostException;
import java.util.List;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * NEW - checks that need more than simple annotations (@Min, @Pattern ... are already on RoutePolicies).
 * Every error becomes HTTP 400 with a clear message, so a broken policy never reaches the gateway.
 */
@Component
public class RoutePolicyValidator {

    private static final Pattern IP_CHARS = Pattern.compile("^[0-9a-fA-F:.]+$");

    private final TargetUrlPolicy targetUrlPolicy;   // SECURITY FIX (B8, SSRF)

    public RoutePolicyValidator(TargetUrlPolicy targetUrlPolicy) {
        this.targetUrlPolicy = targetUrlPolicy;
    }

    /** SECURITY FIX (B8, SSRF): target / JWKS URLs of a route must be public (or explicitly allowlisted). */
    public void validateTarget(String field, String url) {
        targetUrlPolicy.check(field, url);
    }

    public void validate(RoutePolicies policies) {
        if (policies == null) {
            return;
        }
        rejectUnknownFields(policies);   // AUD-9
        if (policies.getCors() != null) {
            RoutePolicies.Cors cors = policies.getCors();
            if (cors.isAllowCredentials() && cors.getAllowedOrigins().contains("*")) {
                fail("cors: allowedOrigins \"*\" can not be combined with allowCredentials=true (browsers reject it)");
            }
            for (String origin : cors.getAllowedOrigins()) {
                if (!"*".equals(origin)) {
                    url("cors.allowedOrigins", origin);
                }
            }
        }
        if (policies.getIpFilter() != null) {
            if (policies.getIpFilter().getAllow() != null) {
                policies.getIpFilter().getAllow().forEach(range -> cidr("ipFilter.allow", range));
            }
            if (policies.getIpFilter().getDeny() != null) {
                policies.getIpFilter().getDeny().forEach(range -> cidr("ipFilter.deny", range));
            }
        }
        if (policies.getLoadBalancing() != null && policies.getLoadBalancing().getUpstreams() != null) {
            for (RoutePolicies.Upstream upstream : policies.getLoadBalancing().getUpstreams()) {
                target("loadBalancing.upstreams.url", upstream.getUrl());
            }
        }
        if (policies.getCanary() != null) {
            target("canary.url", policies.getCanary().getUrl());
            if ((policies.getCanary().getHeaderName() == null) != (policies.getCanary().getHeaderValue() == null)) {
                fail("canary: headerName and headerValue must be set together");
            }
        }
        if (policies.getBlueGreen() != null) {
            target("blueGreen.blueUrl", policies.getBlueGreen().getBlueUrl());
            target("blueGreen.greenUrl", policies.getBlueGreen().getGreenUrl());
            if (policies.getCanary() != null) {
                fail("use either canary OR blueGreen on one route, not both");
            }
        }
        rules("requestTransform", policies.getRequestTransform());
        rules("responseTransform", policies.getResponseTransform());
        if (policies.getStreaming() != null && policies.getStreaming().isEnabled()) {
            if (policies.getCache() != null) {
                fail("streaming can not be combined with cache (a stream is never stored)");
            }
            if (policies.getResponseTransform() != null && !policies.getResponseTransform().isEmpty()) {
                fail("streaming can not be combined with responseTransform (the body is never in memory)");
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /** AUD-9: unknown JSON properties anywhere in the policies of a create/update request -> 400 naming the field. */
    private static void rejectUnknownFields(RoutePolicies p) {
        java.util.List<String> unknown = new java.util.ArrayList<>();
        collect(unknown, "policies", p);
        collect(unknown, "policies.cors", p.getCors());
        collect(unknown, "policies.ipFilter", p.getIpFilter());
        collect(unknown, "policies.waf", p.getWaf());
        collect(unknown, "policies.limits", p.getLimits());
        collect(unknown, "policies.loadBalancing", p.getLoadBalancing());
        if (p.getLoadBalancing() != null && p.getLoadBalancing().getUpstreams() != null) {
            for (int i = 0; i < p.getLoadBalancing().getUpstreams().size(); i++) {
                collect(unknown, "policies.loadBalancing.upstreams[" + i + "]", p.getLoadBalancing().getUpstreams().get(i));
            }
        }
        collect(unknown, "policies.healthCheck", p.getHealthCheck());
        collect(unknown, "policies.circuitBreaker", p.getCircuitBreaker());
        collect(unknown, "policies.retry", p.getRetry());
        collect(unknown, "policies.bulkhead", p.getBulkhead());
        collect(unknown, "policies.cache", p.getCache());
        collect(unknown, "policies.canary", p.getCanary());
        collect(unknown, "policies.blueGreen", p.getBlueGreen());
        collect(unknown, "policies.streaming", p.getStreaming());
        collectAll(unknown, "policies.requestTransform", p.getRequestTransform());
        collectAll(unknown, "policies.responseTransform", p.getResponseTransform());
        if (!unknown.isEmpty()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "Unknown field '" + unknown.get(0) + "'");
        }
    }

    private static void collect(List<String> unknown, String path, in.FluxGateShield.Management.DTOs.Policy.UnknownFieldTracker section) {
        if (section != null) {
            section.unknownFieldNames().forEach(name -> unknown.add(path + "." + name));
        }
    }

    private static void collectAll(List<String> unknown, String path, List<RoutePolicies.TransformRule> rules) {
        if (rules != null) {
            for (int i = 0; i < rules.size(); i++) {
                collect(unknown, path + "[" + i + "]", rules.get(i));
            }
        }
    }

    private void rules(String name, List<RoutePolicies.TransformRule> rules) {
        if (rules == null) {
            return;
        }
        for (RoutePolicies.TransformRule rule : rules) {
            switch (rule.getAction()) {
                case "ADD_FIELD" -> {
                    required(name, "field", rule.getField());
                    if (rule.getValue() == null) {
                        fail(name + ": ADD_FIELD needs a value");
                    }
                }
                case "REMOVE_FIELD" -> required(name, "field", rule.getField());
                case "RENAME_FIELD" -> {
                    required(name, "field", rule.getField());
                    required(name, "newName", rule.getNewName());
                }
                case "REPLACE_TEXT" -> {
                    required(name, "pattern", rule.getPattern());
                    try {
                        Pattern.compile(rule.getPattern());
                    } catch (PatternSyntaxException exception) {
                        fail(name + ": invalid regular expression '" + rule.getPattern() + "'");
                    }
                }
                default -> fail(name + ": unknown action " + rule.getAction());
            }
        }
    }

    private void required(String section, String property, String value) {
        if (value == null || value.isBlank()) {
            fail(section + ": '" + property + "' is required");
        }
    }

    private void url(String name, String value) {
        try {
            URI uri = URI.create(value == null ? "" : value.trim());
            if ((!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))
                    || uri.getHost() == null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            fail(name + ": '" + value + "' is not a valid http(s) URL");
        }
    }

    /**
     * SECURITY FIX (B8, SSRF): load-balancing / canary / blue-green BACKENDS must be public too.
     * B12: kept separate from url() - CORS allowedOrigins are browser origins (e.g. http://localhost:5173), not targets.
     */
    private void target(String name, String value) {
        url(name, value);
        try {
            targetUrlPolicy.check(name, value);
        } catch (ApiException exception) {
            fail(exception.getMessage());
        }
    }

    /** "10.0.0.0/8", "203.0.113.7", "2001:db8::/32" */
    private void cidr(String name, String value) {
        String[] parts = value.trim().split("/");
        if (parts.length > 2 || !IP_CHARS.matcher(parts[0]).matches()) {
            fail(name + ": '" + value + "' is not an IP address or CIDR range");
        }
        try {
            InetAddress address = InetAddress.getByName(parts[0]);   // literal only (checked above) -> no DNS lookup
            int maxBits = address.getAddress().length * 8;
            if (parts.length == 2) {
                int bits = Integer.parseInt(parts[1]);
                if (bits < 0 || bits > maxBits) {
                    fail(name + ": prefix length of '" + value + "' must be 0-" + maxBits);
                }
            }
        } catch (UnknownHostException | NumberFormatException exception) {
            fail(name + ": '" + value + "' is not an IP address or CIDR range");
        }
    }

    private static void fail(String message) {
        throw new ApiException(HttpStatus.BAD_REQUEST, "Invalid policy - " + message);
    }
}
