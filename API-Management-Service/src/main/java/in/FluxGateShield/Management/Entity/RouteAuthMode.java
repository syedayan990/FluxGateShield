package in.FluxGateShield.Management.Entity;

/**
 * How the gateway identifies the caller of a route.
 * <pre>
 *   NONE           -> anyone may call it (old behaviour), rate limit per client IP
 *   API_KEY        -> header "X-API-Key: fgs_..." of a registered consumer
 *   JWT            -> "Authorization: Bearer &lt;token&gt;" from the tenant's OAuth server (checked with JWKS)
 *   API_KEY_OR_JWT -> either of the two
 * </pre>
 */
public enum RouteAuthMode {
    NONE,
    API_KEY,
    JWT,
    API_KEY_OR_JWT;

    public boolean usesJwt() {
        return this == JWT || this == API_KEY_OR_JWT;
    }
}
