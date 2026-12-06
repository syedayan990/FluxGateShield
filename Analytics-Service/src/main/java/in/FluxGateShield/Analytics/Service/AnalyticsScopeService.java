package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Exception.ApiException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Component;

/**
 * Decides WHICH organization's data the caller may see. This is the
 * multi-tenant security rule of the Analytics Service:
 * <ul>
 *   <li>TENANT_ADMIN: always its own organization (from the token). Any
 *       organizationId sent in the URL is ignored -> a tenant can never read another tenant.</li>
 *   <li>PLATFORM_ADMIN: the organizationId from the URL, or null = all organizations.</li>
 * </ul>
 */
@Component
public class AnalyticsScopeService {

    public Long resolveOrganization(Long requestedOrganizationId) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (!(authentication instanceof JwtAuthenticationToken jwtAuthentication)) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Missing token");
        }

        String role = jwtAuthentication.getToken().getClaimAsString("role");

        if ("PLATFORM_ADMIN".equals(role)) {
            return requestedOrganizationId;   // may be null -> all organizations
        }

        if ("TENANT_ADMIN".equals(role)) {
            Object claim = jwtAuthentication.getToken().getClaim("organizationId");
            if (claim instanceof Number number) {
                return number.longValue();
            }
            if (claim instanceof String text && !text.isBlank()) {
                return Long.valueOf(text);
            }
            throw new ApiException(HttpStatus.FORBIDDEN, "Token has no organizationId");
        }

        throw new ApiException(HttpStatus.FORBIDDEN, "Role " + role + " cannot read analytics");
    }
}
