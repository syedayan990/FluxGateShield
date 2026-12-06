package in.FluxGateShield.Gateway.Config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import java.util.List;

/**
 * Security of the GATEWAY itself.
 * <p>
 * BUG FIX: the old config had anyRequest().authenticated() without any login
 * mechanism, so EVERY proxied call got 401 and never reached a backend.
 * <p>
 * The gateway is the public entry point: it lets traffic through and the
 * route policies (allowed methods, rate limit, idempotency, header rules)
 * protect the backends. Authorization headers are forwarded untouched,
 * so backends can still check their own tokens.
 * <p>
 * Next level (optional): per-consumer API keys checked here, see README.
 */
@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            @Value("${gateway.console.allowed-origins:http://localhost:8081}") List<String> consoleOrigins)
            throws Exception {
        http
                .csrf(AbstractHttpConfigurer::disable)            // no browser sessions / cookies here
                .cors(cors -> cors.configurationSource(healthOnlyCors(consoleOrigins)))
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(authorize -> authorize.anyRequest().permitAll());

        return http.build();
    }

    /**
     * CORS ONLY for GET /health, so the admin console (port 8081) can show the gateway status.
     * Tenant API paths get no CORS handling from the gateway on purpose:
     * their backends decide their own CORS headers, which the gateway simply passes through.
     */
    private UrlBasedCorsConfigurationSource healthOnlyCors(List<String> consoleOrigins) {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(consoleOrigins);
        configuration.setAllowedMethods(List.of("GET"));

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/health", configuration);
        source.registerCorsConfiguration("/health/**", configuration);   // NEW: /health/upstreams
        return source;
    }
}
