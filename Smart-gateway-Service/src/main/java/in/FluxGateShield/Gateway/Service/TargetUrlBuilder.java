package in.FluxGateShield.Gateway.Service;

/**
 * Builds the backend URL a request is forwarded to.
 * <pre>
 *   route.pathPattern      = "/acme/orders/**"      (sourcePrefix = "/acme/orders")
 *   route.targetBaseUrl    = "http://localhost:9000"
 *   route.targetPathPrefix = "/api/v1/orders"
 *
 *   client calls  GET /acme/orders/42/items?page=2
 *   remainder   = "/42/items"                 (request path minus sourcePrefix)
 *   forwarded to  GET http://localhost:9000/api/v1/orders/42/items?page=2
 * </pre>
 * This class has no Spring dependency on purpose, so it is easy to unit test.
 */
public final class TargetUrlBuilder {

    private TargetUrlBuilder() {
    }

    public static String build(String targetBaseUrl,
                               String targetPathPrefix,
                               String sourcePrefix,
                               String requestPath,
                               String queryString) {

        String base = stripTrailingSlash(targetBaseUrl == null ? "" : targetBaseUrl.trim());
        String prefix = normalizePrefix(targetPathPrefix);
        String remainder = remainder(sourcePrefix, requestPath);

        StringBuilder url = new StringBuilder(base).append(prefix).append(remainder);
        if (url.length() == base.length()) {
            url.append('/');   // never send "http://host" without a path
        }
        if (queryString != null && !queryString.isEmpty()) {
            url.append('?').append(queryString);
        }
        return url.toString();
    }

    /** Part of the request path after the route's fixed prefix ("" or starts with "/"). */
    static String remainder(String sourcePrefix, String requestPath) {
        String prefix = sourcePrefix == null ? "" : sourcePrefix;
        if (requestPath == null || !requestPath.startsWith(prefix)) {
            return "";
        }
        String rest = requestPath.substring(prefix.length());
        if (rest.isEmpty() || rest.equals("/")) {
            return "";
        }
        return rest.startsWith("/") ? rest : "/" + rest;
    }

    /** "" , "/" , "v1" , "/v1/" -> "" , "" , "/v1" , "/v1" */
    static String normalizePrefix(String targetPathPrefix) {
        if (targetPathPrefix == null) {
            return "";
        }
        String prefix = stripTrailingSlash(targetPathPrefix.trim());
        if (prefix.isEmpty()) {
            return "";
        }
        return prefix.startsWith("/") ? prefix : "/" + prefix;
    }

    private static String stripTrailingSlash(String value) {
        String result = value;
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
