package in.FluxGateShield.Management.Config;

import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.time.LocalDateTime;
import java.util.Locale;

/**
 * One place for technical passwords: the .env file.
 * <p>
 * The V3 Flyway migration seeds the platform admin and the gateway-service account with fixed default
 * password hashes. At startup this class compares FLUXGATESHIELD_GATEWAY_PASSWORD and
 * FLUXGATESHIELD_ADMIN_PASSWORD with the stored hashes and replaces a hash when it differs.
 * The gateway reads the SAME variable, so both sides always match. Rotation = change .env + restart.
 * <p>
 * Timing: runs as {@link SmartInitializingSingleton}, i.e. after Flyway (the repository needs the
 * EntityManagerFactory, which waits for the migration) and BEFORE the embedded web server binds its port,
 * so no login request can ever be checked against a seeded default hash.
 * <p>
 * Fail-fast (fluxgateshield.accounts.passwords-required, default true): startup is aborted when a username
 * or password is empty or the password is still a "change-me" placeholder from .env.example - otherwise
 * the seeded default credential would stay usable. LOCAL DEVELOPMENT ONLY may set
 * FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED=false: then an empty value only logs a warning and leaves
 * that account unchanged.
 */
@Slf4j
@Component
public class AccountPasswordSync implements SmartInitializingSingleton {

    static final String PLACEHOLDER_PREFIX = "change-me";

    private final ManagementUserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final String gatewayUsername;
    private final String gatewayPassword;
    private final String adminUsername;
    private final String adminPassword;
    private final boolean passwordsRequired;

    public AccountPasswordSync(ManagementUserRepository userRepository,
                               PasswordEncoder passwordEncoder,
                               @Value("${fluxgateshield.accounts.gateway.username:gateway-service}") String gatewayUsername,
                               @Value("${fluxgateshield.accounts.gateway.password:}") String gatewayPassword,
                               @Value("${fluxgateshield.accounts.admin.username:}") String adminUsername,
                               @Value("${fluxgateshield.accounts.admin.password:}") String adminPassword,
                               @Value("${fluxgateshield.accounts.passwords-required:true}") boolean passwordsRequired) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.gatewayUsername = gatewayUsername;
        this.gatewayPassword = gatewayPassword;
        this.adminUsername = adminUsername;
        this.adminPassword = adminPassword;
        this.passwordsRequired = passwordsRequired;
    }

    @Override
    public void afterSingletonsInstantiated() {
        validate("FLUXGATESHIELD_GATEWAY_USERNAME", gatewayUsername, "FLUXGATESHIELD_GATEWAY_PASSWORD", gatewayPassword);
        validate("FLUXGATESHIELD_ADMIN_USERNAME", adminUsername, "FLUXGATESHIELD_ADMIN_PASSWORD", adminPassword);
        sync("FLUXGATESHIELD_GATEWAY_USERNAME", gatewayUsername, gatewayPassword);
        sync("FLUXGATESHIELD_ADMIN_USERNAME", adminUsername, adminPassword);
    }

    private void validate(String usernameVariable, String username, String passwordVariable, String password) {
        String problem = null;
        if (isBlank(username)) {
            problem = usernameVariable + " is empty";
        } else if (isBlank(password)) {
            problem = passwordVariable + " is empty";
        } else if (password.strip().toLowerCase(Locale.ROOT).startsWith(PLACEHOLDER_PREFIX)) {
            problem = passwordVariable + " is still the placeholder from .env.example";
        }
        if (problem == null) {
            return;
        }
        if (passwordsRequired) {
            throw new IllegalStateException(problem + " - refusing to start, because the default password seeded"
                    + " by Flyway would stay usable. Set a strong value in .env (local development only:"
                    + " FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED=false).");
        }
        log.warn("{} - FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED=false, so the stored password is kept."
                + " Never run like this in production.", problem);
    }

    private void sync(String usernameVariable, String username, String password) {
        if (isBlank(username) || isBlank(password)) {
            return;
        }
        userRepository.findByUsername(username).ifPresentOrElse(user -> {
            if (!passwordEncoder.matches(password, user.getPasswordHash())) {
                user.setPasswordHash(passwordEncoder.encode(password));
                user.setUpdatedAt(LocalDateTime.now());
                userRepository.save(user);
                log.info("Password of account '{}' updated from the environment", username);
            }
        }, () -> {
            // AUD-1: a wrong username left the Flyway-seeded account with its DEFAULT password and nobody could
            // log in with the configured one -> refuse to start (local opt-out keeps the old warning).
            if (passwordsRequired) {
                throw new IllegalStateException(usernameVariable + " names account '" + username + "', which does not"
                        + " exist - refusing to start, because the account seeded by Flyway would keep its default"
                        + " password. Use the seeded username (see V3__seed_platform_accounts.sql) or create the"
                        + " account first (local development only: FLUXGATESHIELD_ACCOUNT_PASSWORDS_REQUIRED=false).");
            }
            log.warn("Account '{}' does not exist - password from the environment not applied", username);
        });
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
