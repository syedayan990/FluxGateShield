package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.Entity.ApiKey;

import java.time.LocalDateTime;

/** A key as shown in lists: only the prefix, never the secret. */
public record ApiKeyResponse(
        Long id,
        String label,
        String keyPrefix,
        String status,
        LocalDateTime expiresAt,
        LocalDateTime createdAt,
        LocalDateTime revokedAt) {

    public static ApiKeyResponse from(ApiKey key) {
        return new ApiKeyResponse(key.getId(), key.getLabel(), key.getKeyPrefix(), key.getStatus().name(),
                key.getExpiresAt(), key.getCreatedAt(), key.getRevokedAt());
    }
}
