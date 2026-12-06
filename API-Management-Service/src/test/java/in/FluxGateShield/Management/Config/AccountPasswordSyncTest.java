package in.FluxGateShield.Management.Config;

import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Fail-fast + synchronisation rules of AccountPasswordSync. No database: the repository is a mock.
 * All passwords here are test-only values (the real V3 seed hashes are never used).
 */
class AccountPasswordSyncTest {

    private static final String ADMIN = "admin-under-test";
    private static final String GATEWAY = "gateway-under-test";
    private static final String SEEDED_DEFAULT = "seeded-default-for-test";
    private static final String NEW_ADMIN_PASSWORD = "Strong-Admin-Test-Password-1";
    private static final String NEW_GATEWAY_PASSWORD = "Strong-Gateway-Test-Password-1";

    private final PasswordEncoder encoder = new BCryptPasswordEncoder(4);
    private ManagementUserRepository repository;

    @BeforeEach
    void setUp() {
        repository = mock(ManagementUserRepository.class);
    }

    private AccountPasswordSync sync(String gatewayPassword, String adminUsername, String adminPassword, boolean required) {
        return new AccountPasswordSync(repository, encoder, GATEWAY, gatewayPassword, adminUsername, adminPassword, required);
    }

    private ManagementUser seededUser(String username) {
        ManagementUser user = new ManagementUser();
        user.setUsername(username);
        user.setPasswordHash(encoder.encode(SEEDED_DEFAULT));
        when(repository.findByUsername(username)).thenReturn(Optional.of(user));
        return user;
    }

    // ------------------------------------------------------------------ fail-fast (default: required)

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "   ", "\t"})
    void missingOrBlankAdminPasswordAbortsStartupBeforeAnyDatabaseAccess(String adminPassword) {
        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, adminPassword, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_ADMIN_PASSWORD is empty");
        verifyNoInteractions(repository);
    }

    @ParameterizedTest
    @ValueSource(strings = {"change-me-strong-admin-password", "CHANGE-ME", "  change-me-later"})
    void placeholderAdminPasswordAbortsStartup(String adminPassword) {
        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, adminPassword, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_ADMIN_PASSWORD is still the placeholder");
        verifyNoInteractions(repository);
    }

    @Test
    void blankAdminUsernameAbortsStartup() {
        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, " ", NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_ADMIN_USERNAME is empty");
        verifyNoInteractions(repository);
    }

    @Test
    void blankGatewayPasswordAbortsStartup() {
        assertThatThrownBy(() -> sync("", ADMIN, NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_GATEWAY_PASSWORD is empty");
        verifyNoInteractions(repository);
    }

    @Test
    void errorMessageNeverContainsAPassword() {
        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, "change-me-secret-xyz", true).afterSingletonsInstantiated())
                .message()
                .doesNotContain("change-me-secret-xyz")
                .doesNotContain(NEW_GATEWAY_PASSWORD);
    }

    // ------------------------------------------------------------------ successful synchronisation

    @Test
    void environmentPasswordsReplaceTheSeededHashes() {
        ManagementUser admin = seededUser(ADMIN);
        ManagementUser gateway = seededUser(GATEWAY);

        sync(NEW_GATEWAY_PASSWORD, ADMIN, NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated();

        assertThat(encoder.matches(NEW_ADMIN_PASSWORD, admin.getPasswordHash())).isTrue();
        assertThat(encoder.matches(SEEDED_DEFAULT, admin.getPasswordHash())).as("seeded default no longer usable").isFalse();
        assertThat(admin.getUpdatedAt()).isNotNull();
        assertThat(encoder.matches(NEW_GATEWAY_PASSWORD, gateway.getPasswordHash())).isTrue();
        assertThat(encoder.matches(SEEDED_DEFAULT, gateway.getPasswordHash())).isFalse();
        verify(repository).save(admin);
        verify(repository).save(gateway);
    }

    @Test
    void unchangedPasswordIsNotRewritten() {
        ManagementUser admin = seededUser(ADMIN);
        admin.setPasswordHash(encoder.encode(NEW_ADMIN_PASSWORD));
        ManagementUser gateway = seededUser(GATEWAY);
        gateway.setPasswordHash(encoder.encode(NEW_GATEWAY_PASSWORD));

        sync(NEW_GATEWAY_PASSWORD, ADMIN, NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated();

        verify(repository, never()).save(any());
    }

    // AUD-1: this test used passwords-required=true and expected only a warning - that was the bug (the seeded
    // account kept its default password). The "only warns" behaviour is kept for the local opt-out mode.
    @Test
    void missingAccountOnlyWarns() {
        when(repository.findByUsername(any())).thenReturn(Optional.empty());

        assertThatCode(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, NEW_ADMIN_PASSWORD, false).afterSingletonsInstantiated())
                .doesNotThrowAnyException();
        verify(repository, never()).save(any());
    }

    @Test
    void missingAdminAccountAbortsStartupInRequiredMode() {
        seededUser(GATEWAY);
        when(repository.findByUsername(ADMIN)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_ADMIN_USERNAME")
                .hasMessageContaining("'" + ADMIN + "'")
                .hasMessageContaining("does not exist")
                .hasMessageNotContaining(NEW_ADMIN_PASSWORD)
                .hasMessageNotContaining(NEW_GATEWAY_PASSWORD);
    }

    @Test
    void missingGatewayAccountAbortsStartupInRequiredMode() {
        when(repository.findByUsername(GATEWAY)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, NEW_ADMIN_PASSWORD, true).afterSingletonsInstantiated())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_GATEWAY_USERNAME")
                .hasMessageNotContaining(NEW_GATEWAY_PASSWORD);
        verify(repository, never()).save(any());
    }

    // ------------------------------------------------------------------ local-development opt-out

    @Test
    void optOutKeepsOldBehaviourBlankAdminIsLeftAloneGatewayIsStillSynced() {
        ManagementUser admin = seededUser(ADMIN);
        String adminHashBefore = admin.getPasswordHash();
        ManagementUser gateway = seededUser(GATEWAY);

        assertThatCode(() -> sync(NEW_GATEWAY_PASSWORD, ADMIN, "", false).afterSingletonsInstantiated())
                .doesNotThrowAnyException();

        assertThat(admin.getPasswordHash()).isEqualTo(adminHashBefore);
        verify(repository, never()).save(admin);
        assertThat(encoder.matches(NEW_GATEWAY_PASSWORD, gateway.getPasswordHash())).isTrue();
    }
}
