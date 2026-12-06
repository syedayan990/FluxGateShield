package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.Entity.ApiConsumer;

import java.time.LocalDateTime;

public record ConsumerResponse(
        Long id,
        String name,
        String description,
        Long planId,
        String planName,
        String jwtClientId,
        boolean enabled,
        long activeKeys,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static ConsumerResponse from(ApiConsumer consumer, long activeKeys) {
        return new ConsumerResponse(consumer.getId(), consumer.getName(), consumer.getDescription(),
                consumer.getPlan().getId(), consumer.getPlan().getName(), consumer.getJwtClientId(),
                consumer.isEnabled(), activeKeys, consumer.getCreatedAt(), consumer.getUpdatedAt());
    }
}
