package in.FluxGateShield.Management.Config;

import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import in.FluxGateShield.Management.Repository.UserAuthState;
import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

import java.util.Collections;

/**
 * AUD-8: a valid signature is no longer enough - the token's user must still exist and be enabled, still have the
 * role named in the token, and (tenant admins) still belong to the organization named in the token. Otherwise 401
 * (InvalidBearerTokenException -> Bearer error="invalid_token"). Cost: one indexed query per authenticated request.
 * Token format and the granted authority (ROLE_<role>) are unchanged; the gateway-service account is an ordinary user.
 */
@Component
public class ActiveUserJwtConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    static final String INACTIVE = "The user of this token is no longer active";

    private final ManagementUserRepository userRepository;

    public ActiveUserJwtConverter(ManagementUserRepository userRepository) {
        this.userRepository = userRepository;
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        String role = jwt.getClaimAsString("role");
        UserAuthState state = userRepository.findAuthStateByUsername(jwt.getSubject())
                .orElseThrow(() -> new InvalidBearerTokenException(INACTIVE));   // deleted
        if (!state.enabled() || role == null || !role.equals(state.role())) {
            throw new InvalidBearerTokenException(INACTIVE);                   // disabled / role changed
        }
        if ("TENANT_ADMIN".equals(role)) {
            Object claim = jwt.getClaim("organizationId");
            Long tokenOrganization = claim instanceof Number number ? number.longValue() : null;
            if (tokenOrganization == null || !tokenOrganization.equals(state.organizationId())) {
                throw new InvalidBearerTokenException(INACTIVE);               // moved to / recreated in another org
            }
        }
        return new JwtAuthenticationToken(jwt, Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + role)),
                jwt.getSubject());
    }
}
