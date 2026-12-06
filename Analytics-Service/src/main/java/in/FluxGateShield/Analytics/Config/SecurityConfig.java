
package in.FluxGateShield.Analytics.Config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.AbstractOAuth2TokenAuthenticationToken;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

@Configuration
public class SecurityConfig {

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            @Value("${security.cors.allowed-origins:http://localhost:8081}")
            List<String> allowedOrigins) throws Exception {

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

                        // Prometheus metrics: GET access only
                        .requestMatchers(
                                HttpMethod.GET,
                                "/actuator/prometheus"
                        ).permitAll()

                        // Public health endpoint
                        .requestMatchers(
        HttpMethod.GET,
        "/actuator/health",
        "/health"
).permitAll()

                        // All other Analytics APIs require JWT
                        .anyRequest().authenticated()
                )

                .oauth2ResourceServer(resourceServer ->
                        resourceServer.jwt(jwt ->
                                jwt.jwtAuthenticationConverter(
                                        jwtAuthenticationConverter()
                                )
                        )
                );

        return http.build();
    }

    private CorsConfigurationSource corsConfigurationSource(
            List<String> allowedOrigins) {

        CorsConfiguration configuration = new CorsConfiguration();

        configuration.setAllowedOrigins(allowedOrigins);
        configuration.setAllowedMethods(
                List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS")
        );
        configuration.setAllowedHeaders(
                List.of("Authorization", "Content-Type", "X-Correlation-Id")
        );
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source =
                new UrlBasedCorsConfigurationSource();

        source.registerCorsConfiguration("/**", configuration);

        return source;
    }

    @Bean
    public JwtDecoder jwtDecoder(
            @Value("${security.jwt.secret}") String secret,
            @Value("${security.jwt.previous-secrets:}") String previousSecrets) {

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

    private Converter<Jwt, AbstractOAuth2TokenAuthenticationToken>
    jwtAuthenticationConverter() {

        return jwt -> {

            String role = jwt.getClaimAsString("role");

            return new JwtAuthenticationToken(
                    jwt,
                    Collections.singletonList(
                            new SimpleGrantedAuthority("ROLE_" + role)
                    ),
                    jwt.getSubject()
            );
        };
    }
}
