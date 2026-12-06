package in.FluxGateShield.Management.Repository;

/** AUD-8: the only user data needed to accept a token - loaded with one indexed query, no entity / lazy loading. */
public record UserAuthState(boolean enabled, String role, Long organizationId) {
}
