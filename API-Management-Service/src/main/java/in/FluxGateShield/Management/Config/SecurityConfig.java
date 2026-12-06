
package in.FluxGateShield.Management.Config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            @Value("${security.cors.allowed-origins:http://localhost:8082}")
            List<String> allowedOrigins,
            ActiveUserJwtConverter activeUserJwtConverter) throws Exception {

        http
                .csrf(csrf -> csrf.disable())

                .cors(cors ->
                        cors.configurationSource(
                                corsConfigurationSource(allowedOrigins)
                        )
                )

                .sessionManagement(session ->
                        session.sessionCreationPolicy(
                                SessionCreationPolicy.STATELESS
                        )
                )

                .authorizeHttpRequests(authorize -> authorize

                        // Prometheus metrics access: GET only
                        .requestMatchers(
                                HttpMethod.GET,
                                "/actuator/prometheus"
                        ).permitAll()

                        // Public endpoints
                        .requestMatchers(
                                "/",
                                "/index.html",
                                "/favicon.ico",
                                "/console",
                                "/console/**",
                                "/health",
                                "/api/auth/login"
                        ).permitAll()

                        // Platform admin APIs
                        .requestMatchers("/api/platform/**")
                        .hasRole("PLATFORM_ADMIN")

                        // Tenant admin APIs
                        .requestMatchers("/api/tenant/**")
                        .hasRole("TENANT_ADMIN")

                        // Gateway service APIs
                        .requestMatchers("/api/gateway/**")
                        .hasRole("GATEWAY_SERVICE")

                        // Everything else requires JWT authentication
                        .anyRequest().authenticated()
                )

                .oauth2ResourceServer(resourceServer ->
                        resourceServer.jwt(jwt ->
                                jwt.jwtAuthenticationConverter(
                                        activeUserJwtConverter   // AUD-8: user must still exist / be enabled
                                )
                        )
                );

        return http.build();
    }

    /**
     * CORS configuration.
     */
    private CorsConfigurationSource corsConfigurationSource(
            List<String> allowedOrigins) {

        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOrigins(allowedOrigins);

        configuration.setAllowedMethods(
                List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        );

        configuration.setAllowedHeaders(
                List.of(
                        "Authorization",
                        "Content-Type",
                        "X-Correlation-Id"
                )
        );

        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", configuration);

        return source;
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public JwtEncoder jwtEncoder(
            @Value("${security.jwt.secret}") String secret) {

        SecretKey secretKey = new SecretKeySpec(
                secret.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        );

        return NimbusJwtEncoder.withSecretKey(secretKey)
                .algorithm(MacAlgorithm.HS256)
                .build();
    }

    /**
     * Supports current JWT secret and previous secrets
     * during key rotation.
     */
    @Bean
    public JwtDecoder jwtDecoder(
            @Value("${security.jwt.secret}") String secret,
            @Value("${security.jwt.previous-secrets:}")
            String previousSecrets) {

        List<JwtDecoder> decoders = new ArrayList<>();

        decoders.add(hmacDecoder(secret));

        for (String old : previousSecrets.split(",")) {
            if (!old.isBlank()) {
                decoders.add(hmacDecoder(old.trim()));
            }
        }

        if (decoders.size() == 1) {
            return decoders.get(0);
        }

        return token -> {

            BadJwtException firstError = null;

            for (JwtDecoder decoder : decoders) {
                try {
                    return decoder.decode(token);
                } catch (BadJwtException exception) {

                    if (firstError == null) {
                        firstError = exception;
                    }
                }
            }

            throw firstError;
        };
    }

    private static JwtDecoder hmacDecoder(String secret) {

        SecretKey secretKey = new SecretKeySpec(
                secret.getBytes(StandardCharsets.UTF_8),
                "HmacSHA256"
        );

        return NimbusJwtDecoder.withSecretKey(secretKey)
                .macAlgorithm(MacAlgorithm.HS256)
                .build();
    }

    // AUD-8: the former inline converter (role claim -> ROLE_<role>) moved to ActiveUserJwtConverter, which also checks
    // that the token's user still exists, is enabled and still belongs to the token's organization.
}
