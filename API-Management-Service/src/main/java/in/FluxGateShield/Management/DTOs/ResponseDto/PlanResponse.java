package in.FluxGateShield.Management.DTOs.ResponseDto;

import in.FluxGateShield.Management.Entity.ConsumerPlan;

import java.time.LocalDateTime;

public record PlanResponse(
        Long id,
        String name,
        String description,
        Integer requestsPerMinute,
        Integer requestsPerDay,
        Integer requestsPerMonth,
        LocalDateTime createdAt,
        LocalDateTime updatedAt) {

    public static PlanResponse from(ConsumerPlan plan) {
        return new PlanResponse(plan.getId(), plan.getName(), plan.getDescription(),
                plan.getRequestsPerMinute(), plan.getRequestsPerDay(), plan.getRequestsPerMonth(),
                plan.getCreatedAt(), plan.getUpdatedAt());
    }
}
