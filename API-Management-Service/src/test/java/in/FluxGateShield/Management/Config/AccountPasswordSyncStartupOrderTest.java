package in.FluxGateShield.Management.Config;

import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.tomcat.servlet.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.servlet.context.ServletWebServerInitializedEvent;
import org.springframework.context.ApplicationListener;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Startup ORDER with a REAL embedded Tomcat (random port), no database, no project properties/.env:
 * the password sync must finish before the web server starts accepting requests, and a failed check
 * must stop the application before the port is ever opened.
 */
class AccountPasswordSyncStartupOrderTest {

    static final AtomicBoolean webServerStarted = new AtomicBoolean();
    static final List<Boolean> webServerStartedAtSync = new CopyOnWriteArrayList<>();

    @BeforeEach
    void reset() {
        webServerStarted.set(false);
        webServerStartedAtSync.clear();
    }

    @Configuration(proxyBeanMethods = false)
    @Import(AccountPasswordSync.class)
    static class WebApp {

        @Bean
        TomcatServletWebServerFactory tomcat() {
            return new TomcatServletWebServerFactory(0);
        }

        @Bean
        PasswordEncoder passwordEncoder() {
            return new BCryptPasswordEncoder(4);
        }

        @Bean
        ManagementUserRepository managementUserRepository() {
            ManagementUserRepository repository = mock(ManagementUserRepository.class);
            when(repository.findByUsername(anyString())).thenAnswer(invocation -> {
                webServerStartedAtSync.add(webServerStarted.get());
                ManagementUser user = new ManagementUser();
                user.setUsername(invocation.getArgument(0));
                user.setPasswordHash("$2a$04$notARealHashJustForTheOrderTestxxxxxxxxxxxxxxxxxxxxx");
                return Optional.of(user);
            });
            return repository;
        }

        @Bean
        ApplicationListener<ServletWebServerInitializedEvent> webServerStartedListener() {
            return event -> webServerStarted.set(true);
        }
    }

    private ConfigurableApplicationContext start(String adminPassword) {
        return new SpringApplicationBuilder(WebApp.class)
                .web(WebApplicationType.SERVLET)
                .run("--spring.config.name=account-sync-order-test-no-such-file",
                        "--fluxgateshield.accounts.gateway.username=gateway-under-test",
                        "--fluxgateshield.accounts.gateway.password=Strong-Gateway-Test-Password-1",
                        "--fluxgateshield.accounts.admin.username=admin-under-test",
                        "--fluxgateshield.accounts.admin.password=" + adminPassword,
                        "--fluxgateshield.accounts.passwords-required=true");
    }

    @Test
    void passwordsAreSynchronisedBeforeTheWebServerAcceptsRequests() {
        try (ConfigurableApplicationContext ignored = start("Strong-Admin-Test-Password-1")) {
            assertThat(webServerStartedAtSync).as("both accounts looked up").containsExactly(false, false);
            assertThat(webServerStarted).as("web server did start afterwards").isTrue();
        }
    }

    @Test
    void blankAdminPasswordStopsStartupBeforeThePortIsOpened() {
        assertThatThrownBy(() -> start("").close())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("FLUXGATESHIELD_ADMIN_PASSWORD is empty");
        assertThat(webServerStarted).as("web server never started").isFalse();
        assertThat(webServerStartedAtSync).as("no account touched").isEmpty();
    }
}
