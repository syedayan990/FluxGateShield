package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.TenantAdminRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.LoginResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.TenantAdminResponse;
import in.FluxGateShield.Management.DTOs.RequestDto.LoginRequest;
import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import in.FluxGateShield.Management.Entity.Roles;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import in.FluxGateShield.Management.Repository.OrganizationRepository;
import in.FluxGateShield.Management.Repository.RoleRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.spec.SecretKeySpec;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * B1: PUT .../tenant-admin must store a BCrypt hash (same encoder as create), so login works with the new
 * password and fails with the old one; the password is never returned or logged.
 * Real BCryptPasswordEncoder + real HS256 JwtEncoder (test-only key), repositories mocked.
 */
@ExtendWith(OutputCaptureExtension.class)
class OrganizationServiceTenantAdminUpdateTest {

    private static final String OLD_PASSWORD = "Old-Pass-1234567890";
    private static final String NEW_PASSWORD = "New-Pass-0987654321-xyz";

    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final ManagementUserRepository users = mock(ManagementUserRepository.class);
    private final PasswordEncoder encoder = new BCryptPasswordEncoder();
    private final OrganizationService service = new OrganizationService(organizations, users, mock(RoleRepository.class),
            encoder, mock(TenantContextService.class), mock(AuditService.class), mock(GatewayConfigurationEventService.class));
    private final AuthenticationService authentication = new AuthenticationService(users, encoder,
            NimbusJwtEncoder.withSecretKey(new SecretKeySpec(
                    "test-only-hs256-key-not-a-real-secret-0123456789".getBytes(StandardCharsets.UTF_8), "HmacSHA256"))
                    .algorithm(MacAlgorithm.HS256).build(),
            3600L);

    private ManagementUser user;

    @BeforeEach
    void setUp() {
        Organization organization = new Organization();
        organization.setId(1L);
        organization.setStatus(OrganizationStatus.ACTIVE);
        Roles role = new Roles();
        role.setName("TENANT_ADMIN");

        user = new ManagementUser();
        user.setId(5L);
        user.setOrganization(organization);
        user.setRole(role);
        user.setUsername("tenant-a");
        user.setPasswordHash(encoder.encode(OLD_PASSWORD));
        user.setEnabled(true);

        when(organizations.findByIdAndStatusNot(1L, OrganizationStatus.DELETED)).thenReturn(Optional.of(organization));
        when(users.findByOrganizationId(1L)).thenReturn(Optional.of(user));
        when(users.findByUsername("tenant-a")).thenReturn(Optional.of(user));
        when(users.existsByUsername(anyString())).thenReturn(false);
    }

    @Test
    void updateStoresBcryptHashNotThePassword() {
        TenantAdminResponse response = service.updateTenantAdmin(1L, request("tenant-a", NEW_PASSWORD));

        String stored = user.getPasswordHash();
        assertThat(stored).isNotEqualTo(NEW_PASSWORD).doesNotContain(NEW_PASSWORD);
        assertThat(stored).matches("^\\$2[aby]\\$\\d{2}\\$.{53}$");   // BCrypt format, 60 chars
        assertThat(encoder.matches(NEW_PASSWORD, stored)).isTrue();
        assertThat(encoder.matches(OLD_PASSWORD, stored)).isFalse();
        assertThat(response.getId()).isEqualTo(5L);
        assertThat(response.getUsername()).isEqualTo("tenant-a");
    }

    @Test
    void loginWorksWithNewPasswordAndFailsWithOldOne() {
        service.updateTenantAdmin(1L, request("tenant-a", NEW_PASSWORD));

        LoginResponse ok = authentication.login(login("tenant-a", NEW_PASSWORD));
        assertThat(ok.getToken()).isNotBlank();
        assertThat(ok.getRole()).isEqualTo("TENANT_ADMIN");
        assertThat(ok.getOrganizationId()).isEqualTo(1L);

        assertThatThrownBy(() -> authentication.login(login("tenant-a", OLD_PASSWORD)))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.UNAUTHORIZED));
    }

    @Test
    void passwordIsNeverReturnedOrLogged(CapturedOutput output) {
        TenantAdminResponse response = service.updateTenantAdmin(1L, request("tenant-a", NEW_PASSWORD));

        assertThat(Arrays.stream(TenantAdminResponse.class.getDeclaredFields()).map(Field::getName))
                .noneMatch(name -> name.toLowerCase().contains("password"));
        assertThat(response.toString()).doesNotContain(NEW_PASSWORD);
        assertThat(output.getAll()).doesNotContain(NEW_PASSWORD).doesNotContain(user.getPasswordHash());
    }

    private static TenantAdminRequest request(String username, String password) {
        TenantAdminRequest request = new TenantAdminRequest();
        request.setUsername(username);
        request.setPassword(password);
        request.setEnabled(true);
        return request;
    }

    private static LoginRequest login(String username, String password) {
        LoginRequest request = new LoginRequest();
        request.setUsername(username);
        request.setPassword(password);
        return request;
    }
}
