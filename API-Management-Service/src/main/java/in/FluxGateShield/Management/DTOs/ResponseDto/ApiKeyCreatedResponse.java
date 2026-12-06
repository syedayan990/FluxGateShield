package in.FluxGateShield.Management.DTOs.ResponseDto;

/**
 * Returned ONLY by "create key". apiKey is the full secret; it is not stored anywhere
 * and can never be shown again - the client must copy it now.
 */
public record ApiKeyCreatedResponse(ApiKeyResponse key, String apiKey, String message) {
}
