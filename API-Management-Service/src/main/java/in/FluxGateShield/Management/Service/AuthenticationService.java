package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.LoginRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.LoginResponse;
import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ManagementUserRepository;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;

@Service
public class AuthenticationService {

    private final ManagementUserRepository managementUserRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtEncoder jwtEncoder;
    private final Long expirationSeconds;

    public AuthenticationService(
            ManagementUserRepository managementUserRepository,
            PasswordEncoder passwordEncoder,
            JwtEncoder jwtEncoder,
            @Value("${security.jwt.expiration-seconds}")
            Long expirationSeconds) {

        this.managementUserRepository = managementUserRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtEncoder = jwtEncoder;
        this.expirationSeconds = expirationSeconds;
    }

    @Transactional(readOnly = true)
    public LoginResponse login(LoginRequest loginRequest) {

        // Find user
        ManagementUser user = managementUserRepository
                .findByUsername(loginRequest.getUsername())
                .orElseThrow(this::invalidCredentials);

        // Verify user status and password
        if (!user.isEnabled() ||
                !passwordEncoder.matches(
                        loginRequest.getPassword(),
                        user.getPasswordHash())) {

            throw invalidCredentials();
        }

        // Verify organization status
        if (user.getOrganization() != null &&
                user.getOrganization().getStatus()
                        != OrganizationStatus.ACTIVE) {

            throw new ApiException(
                    HttpStatus.FORBIDDEN,
                    "Organization is not active"
            );
        }

        // Prepare JWT claims
        Instant issuedAt = Instant.now();

        String role = user.getRole().getName();

        Long organizationId = user.getOrganization() == null
                ? null
                : user.getOrganization().getId();

        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer("FluxGateShield-api-management")
                .issuedAt(issuedAt)
                .expiresAt(issuedAt.plusSeconds(expirationSeconds))
                .subject(user.getUsername())
                .claim("role", role);

        // Add organization ID only for tenant users
        if (organizationId != null) {
            claims.claim("organizationId", organizationId);
        }

        // Create JWT header
        JwsHeader header = JwsHeader
                .with(MacAlgorithm.HS256)
                .build();

        // Generate JWT
        String token = jwtEncoder.encode(
                JwtEncoderParameters.from(header, claims.build())
        ).getTokenValue();

        // Return response
        return new LoginResponse(
                token,
                "Bearer",
                user.getId(),
                expirationSeconds,
                role,
                organizationId
        );
    }

    private RuntimeException invalidCredentials() {
        return new ApiException(
                HttpStatus.UNAUTHORIZED,
                "Invalid credentials"
        );
    }
}


