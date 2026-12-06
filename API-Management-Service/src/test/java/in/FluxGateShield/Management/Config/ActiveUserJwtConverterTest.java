package in.FluxGateShield.Management.Config;

import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import in.FluxGateShield.Management.Repository.UserAuthState;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.InvalidBearerTokenException;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUD-8: tokens of deleted / disabled / moved users are rejected; normal tokens (incl. gateway-service) unchanged. */
class ActiveUserJwtConverterTest {

    private final ManagementUserRepository repository = mock(ManagementUserRepository.class);
    private final ActiveUserJwtConverter converter = new ActiveUserJwtConverter(repository);

    @Test
    void activeTenantAdminKeepsItsRoleAuthority() {
        when(repository.findAuthStateByUsername("tenant-a")).thenReturn(Optional.of(new UserAuthState(true, "TENANT_ADMIN", 6L)));
        AbstractAuthenticationToken auth = converter.convert(jwt("tenant-a", "TENANT_ADMIN", 6L));
        assertThat(auth.getAuthorities()).extracting(Object::toString).containsExactly("ROLE_TENANT_ADMIN");
        assertThat(auth.getName()).isEqualTo("tenant-a");
        verify(repository).findAuthStateByUsername("tenant-a");   // exactly one lookup
    }

    @Test
    void platformAdminAndGatewayServiceAccountsStillWork() {
        when(repository.findAuthStateByUsername("Syed-Ayan")).thenReturn(Optional.of(new UserAuthState(true, "PLATFORM_ADMIN", null)));
        when(repository.findAuthStateByUsername("gateway-service")).thenReturn(Optional.of(new UserAuthState(true, "GATEWAY_SERVICE", null)));
        assertThat(converter.convert(jwt("Syed-Ayan", "PLATFORM_ADMIN", null)).getAuthorities())
                .extracting(Object::toString).containsExactly("ROLE_PLATFORM_ADMIN");
        assertThat(converter.convert(jwt("gateway-service", "GATEWAY_SERVICE", null)).getAuthorities())
                .extracting(Object::toString).containsExactly("ROLE_GATEWAY_SERVICE");
    }

    @Test
    void deletedUserIsRejected() {
        when(repository.findAuthStateByUsername("gone")).thenReturn(Optional.empty());
        assertThatThrownBy(() -> converter.convert(jwt("gone", "TENANT_ADMIN", 6L))).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void disabledUserIsRejected() {
        when(repository.findAuthStateByUsername("off")).thenReturn(Optional.of(new UserAuthState(false, "TENANT_ADMIN", 6L)));
        assertThatThrownBy(() -> converter.convert(jwt("off", "TENANT_ADMIN", 6L))).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void tenantAdminOfAnotherOrganizationIsRejected() {
        when(repository.findAuthStateByUsername("moved")).thenReturn(Optional.of(new UserAuthState(true, "TENANT_ADMIN", 7L)));
        assertThatThrownBy(() -> converter.convert(jwt("moved", "TENANT_ADMIN", 6L))).isInstanceOf(InvalidBearerTokenException.class);
    }

    @Test
    void changedRoleIsRejected() {
        when(repository.findAuthStateByUsername("x")).thenReturn(Optional.of(new UserAuthState(true, "TENANT_ADMIN", 6L)));
        assertThatThrownBy(() -> converter.convert(jwt("x", "PLATFORM_ADMIN", null))).isInstanceOf(InvalidBearerTokenException.class);
    }

    private static Jwt jwt(String subject, String role, Long organizationId) {
        Jwt.Builder builder = Jwt.withTokenValue("test-token").header("alg", "HS256").subject(subject).claim("role", role)
                .issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(60));
        if (organizationId != null) {
            builder.claim("organizationId", organizationId);
        }
        return builder.build();
    }
}
