package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.ApiKeyRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.ConsumerRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.PlanRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.ApiKeyCreatedResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.ApiKeyResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.ConsumerResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.GatewayConsumerResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.PlanResponse;
import in.FluxGateShield.Management.Entity.*;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ApiConsumerRepository;
import in.FluxGateShield.Management.Repository.ApiKeyRepository;
import in.FluxGateShield.Management.Repository.ConsumerPlanRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;

/**
 * Plans, consumers and API keys of the logged-in tenant + the export for the gateway.
 * <p>
 * Every change publishes a gateway configuration event on Kafka (after the DB commit),
 * so all gateways reload consumers within a second - a revoked key stops working immediately.
 */
@Service
public class ConsumerService {

    /** Visible part of every key, so a leaked key in a log file is easy to recognise. */
    public static final String KEY_PREFIX = "fgs_";

    private static final SecureRandom RANDOM = new SecureRandom();

    private final ConsumerPlanRepository planRepository;
    private final ApiConsumerRepository consumerRepository;
    private final ApiKeyRepository apiKeyRepository;
    private final TenantContextService tenantContextService;
    private final AuditService auditService;
    private final GatewayConfigurationEventService gatewayConfigurationEventService;

    public ConsumerService(ConsumerPlanRepository planRepository,
                           ApiConsumerRepository consumerRepository,
                           ApiKeyRepository apiKeyRepository,
                           TenantContextService tenantContextService,
                           AuditService auditService,
                           GatewayConfigurationEventService gatewayConfigurationEventService) {
        this.planRepository = planRepository;
        this.consumerRepository = consumerRepository;
        this.apiKeyRepository = apiKeyRepository;
        this.tenantContextService = tenantContextService;
        this.auditService = auditService;
        this.gatewayConfigurationEventService = gatewayConfigurationEventService;
    }

    // ================================================================== PLANS

    @Transactional(readOnly = true)
    public List<PlanResponse> findPlans() {
        Organization organization = tenantContextService.getOrganization();
        return planRepository.findAllByOrganizationIdOrderByNameAsc(organization.getId())
                .stream().map(PlanResponse::from).toList();
    }

    @Transactional
    public PlanResponse createPlan(PlanRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        String name = request.getName().trim();
        if (planRepository.existsByOrganizationIdAndNameIgnoreCase(organization.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "A plan with this name already exists");
        }
        ConsumerPlan plan = new ConsumerPlan();
        plan.setOrganization(organization);
        plan.setCreatedAt(LocalDateTime.now());
        applyPlan(plan, request);
        planRepository.save(plan);
        auditService.record(organization, "CREATE_PLAN", "CONSUMER_PLAN", String.valueOf(plan.getId()),
                startedAt, "plan '" + plan.getName() + "' created: " + limits(plan));
        return PlanResponse.from(plan);
    }

    @Transactional
    public PlanResponse updatePlan(Long id, PlanRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ConsumerPlan plan = getOwnedPlan(id, organization.getId());
        String name = request.getName().trim();
        if (!plan.getName().equalsIgnoreCase(name)
                && planRepository.existsByOrganizationIdAndNameIgnoreCase(organization.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "A plan with this name already exists");
        }
        applyPlan(plan, request);
        auditService.record(organization, "UPDATE_PLAN", "CONSUMER_PLAN", String.valueOf(plan.getId()),
                startedAt, "plan '" + plan.getName() + "' updated: " + limits(plan));
        notifyGateway(organization, "PLAN_UPDATED");     // quotas of its consumers changed
        return PlanResponse.from(plan);
    }

    @Transactional
    public void deletePlan(Long id) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ConsumerPlan plan = getOwnedPlan(id, organization.getId());
        if (consumerRepository.existsByPlanId(plan.getId())) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Plan is still used by consumers. Move them to another plan first.");
        }
        planRepository.delete(plan);
        auditService.record(organization, "DELETE_PLAN", "CONSUMER_PLAN", String.valueOf(id),
                startedAt, "plan '" + plan.getName() + "' deleted");
    }

    // ================================================================== CONSUMERS

    @Transactional(readOnly = true)
    public List<ConsumerResponse> findConsumers() {
        Organization organization = tenantContextService.getOrganization();
        List<ConsumerResponse> result = new ArrayList<>();
        for (ApiConsumer consumer : consumerRepository.findAllByOrganizationIdOrderByNameAsc(organization.getId())) {
            result.add(toResponse(consumer));
        }
        return result;
    }

    @Transactional
    public ConsumerResponse createConsumer(ConsumerRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        String name = request.getName().trim();
        if (consumerRepository.existsByOrganizationIdAndNameIgnoreCase(organization.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "A consumer with this name already exists");
        }
        ApiConsumer consumer = new ApiConsumer();
        consumer.setOrganization(organization);
        consumer.setCreatedAt(LocalDateTime.now());
        applyConsumer(consumer, request, organization);
        consumerRepository.save(consumer);
        auditService.record(organization, "CREATE_CONSUMER", "API_CONSUMER", String.valueOf(consumer.getId()),
                startedAt, "consumer '" + consumer.getName() + "' created on plan '" + consumer.getPlan().getName() + "'");
        notifyGateway(organization, "CONSUMER_CREATED");
        return toResponse(consumer);
    }

    @Transactional
    public ConsumerResponse updateConsumer(Long id, ConsumerRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ApiConsumer consumer = getOwnedConsumer(id, organization.getId());
        String name = request.getName().trim();
        if (!consumer.getName().equalsIgnoreCase(name)
                && consumerRepository.existsByOrganizationIdAndNameIgnoreCase(organization.getId(), name)) {
            throw new ApiException(HttpStatus.CONFLICT, "A consumer with this name already exists");
        }
        applyConsumer(consumer, request, organization);
        auditService.record(organization, "UPDATE_CONSUMER", "API_CONSUMER", String.valueOf(consumer.getId()),
                startedAt, "consumer '" + consumer.getName() + "' updated (plan '" + consumer.getPlan().getName()
                        + "', enabled=" + consumer.isEnabled() + ")");
        notifyGateway(organization, "CONSUMER_UPDATED");
        return toResponse(consumer);
    }

    @Transactional
    public void deleteConsumer(Long id) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ApiConsumer consumer = getOwnedConsumer(id, organization.getId());
        apiKeyRepository.deleteAllByConsumerId(consumer.getId());
        consumerRepository.delete(consumer);
        auditService.record(organization, "DELETE_CONSUMER", "API_CONSUMER", String.valueOf(id),
                startedAt, "consumer '" + consumer.getName() + "' and all its keys deleted");
        notifyGateway(organization, "CONSUMER_DELETED");
    }

    // ================================================================== API KEYS

    @Transactional(readOnly = true)
    public List<ApiKeyResponse> findKeys(Long consumerId) {
        Organization organization = tenantContextService.getOrganization();
        ApiConsumer consumer = getOwnedConsumer(consumerId, organization.getId());
        return apiKeyRepository.findAllByConsumerIdOrderByCreatedAtDesc(consumer.getId())
                .stream().map(ApiKeyResponse::from).toList();
    }

    @Transactional
    public ApiKeyCreatedResponse createKey(Long consumerId, ApiKeyRequest request) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ApiConsumer consumer = getOwnedConsumer(consumerId, organization.getId());

        String rawKey = generateKey();
        ApiKey key = new ApiKey();
        key.setConsumer(consumer);
        key.setLabel(blankToNull(request.getLabel()));
        key.setKeyPrefix(rawKey.substring(0, 12));
        key.setKeyHash(sha256(rawKey));
        key.setStatus(ApiKeyStatus.ACTIVE);
        key.setCreatedAt(LocalDateTime.now());
        if (request.getExpiresInDays() != null) {
            key.setExpiresAt(LocalDateTime.now().plusDays(request.getExpiresInDays()));
        }
        apiKeyRepository.save(key);

        auditService.record(organization, "CREATE_API_KEY", "API_KEY", String.valueOf(key.getId()),
                startedAt, "key " + key.getKeyPrefix() + "... created for consumer '" + consumer.getName() + "'");
        notifyGateway(organization, "API_KEY_CREATED");
        return new ApiKeyCreatedResponse(ApiKeyResponse.from(key), rawKey,
                "Copy this key now. It is stored only as a hash and cannot be shown again.");
    }

    @Transactional
    public void revokeKey(Long consumerId, Long keyId) {
        long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ApiConsumer consumer = getOwnedConsumer(consumerId, organization.getId());
        ApiKey key = apiKeyRepository.findByIdAndConsumerId(keyId, consumer.getId())
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "API key not found"));
        if (key.getStatus() == ApiKeyStatus.REVOKED) {
            return;   // already revoked: nothing to do (idempotent)
        }
        key.setStatus(ApiKeyStatus.REVOKED);
        key.setRevokedAt(LocalDateTime.now());
        auditService.record(organization, "REVOKE_API_KEY", "API_KEY", String.valueOf(key.getId()),
                startedAt, "key " + key.getKeyPrefix() + "... of consumer '" + consumer.getName() + "' revoked");
        notifyGateway(organization, "API_KEY_REVOKED");
    }

    // ================================================================== GATEWAY EXPORT

    /** Everything the gateway needs: enabled consumers of ACTIVE organizations, their plan and ACTIVE keys. */
    @Transactional(readOnly = true)
    public List<GatewayConsumerResponse> findAllForGateway() {
        List<ApiConsumer> consumers = consumerRepository.findAllByEnabledTrueAndOrganizationStatus(OrganizationStatus.ACTIVE);
        if (consumers.isEmpty()) {
            return List.of();
        }
        Map<Long, List<GatewayConsumerResponse.GatewayApiKey>> keysByConsumer = new HashMap<>();
        List<Long> ids = consumers.stream().map(ApiConsumer::getId).toList();
        LocalDateTime now = LocalDateTime.now();
        for (ApiKey key : apiKeyRepository.findAllByConsumerIdInAndStatus(ids, ApiKeyStatus.ACTIVE)) {
            if (key.getExpiresAt() != null && key.getExpiresAt().isBefore(now)) {
                continue;   // already expired, no need to send it
            }
            Long expiresAtMs = key.getExpiresAt() == null ? null
                    : key.getExpiresAt().atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
            keysByConsumer.computeIfAbsent(key.getConsumer().getId(), id -> new ArrayList<>())
                    .add(new GatewayConsumerResponse.GatewayApiKey(key.getKeyHash(), expiresAtMs));
        }
        List<GatewayConsumerResponse> result = new ArrayList<>();
        for (ApiConsumer consumer : consumers) {
            ConsumerPlan plan = consumer.getPlan();
            result.add(new GatewayConsumerResponse(
                    consumer.getId(),
                    consumer.getOrganization().getId(),
                    consumer.getName(),
                    consumer.getJwtClientId(),
                    plan.getName(),
                    plan.getRequestsPerMinute(),
                    plan.getRequestsPerDay(),
                    plan.getRequestsPerMonth(),
                    keysByConsumer.getOrDefault(consumer.getId(), List.of())));
        }
        return result;
    }

    // ================================================================== helpers

    private void applyPlan(ConsumerPlan plan, PlanRequest request) {
        plan.setName(request.getName().trim());
        plan.setDescription(blankToNull(request.getDescription()));
        plan.setRequestsPerMinute(request.getRequestsPerMinute());
        plan.setRequestsPerDay(request.getRequestsPerDay());
        plan.setRequestsPerMonth(request.getRequestsPerMonth());
        plan.setUpdatedAt(LocalDateTime.now());
    }

    private void applyConsumer(ApiConsumer consumer, ConsumerRequest request, Organization organization) {
        ConsumerPlan plan = getOwnedPlan(request.getPlanId(), organization.getId());
        String jwtClientId = blankToNull(request.getJwtClientId());
        if (jwtClientId != null) {
            consumerRepository.findByOrganizationIdAndJwtClientId(organization.getId(), jwtClientId)
                    .filter(other -> !other.getId().equals(consumer.getId()))
                    .ifPresent(other -> {
                        throw new ApiException(HttpStatus.CONFLICT,
                                "JWT client id is already used by consumer '" + other.getName() + "'");
                    });
        }
        consumer.setName(request.getName().trim());
        consumer.setDescription(blankToNull(request.getDescription()));
        consumer.setPlan(plan);
        consumer.setJwtClientId(jwtClientId);
        consumer.setEnabled(request.getEnabled() == null || request.getEnabled());
        consumer.setUpdatedAt(LocalDateTime.now());
    }

    private ConsumerResponse toResponse(ApiConsumer consumer) {
        return ConsumerResponse.from(consumer,
                apiKeyRepository.countByConsumerIdAndStatus(consumer.getId(), ApiKeyStatus.ACTIVE));
    }

    private ConsumerPlan getOwnedPlan(Long id, Long organizationId) {
        return planRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Plan not found"));
    }

    private ApiConsumer getOwnedConsumer(Long id, Long organizationId) {
        return consumerRepository.findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Consumer not found"));
    }

    /** routeId = null -> Kafka key "orgId:organization"; the gateway reloads routes AND consumers. */
    private void notifyGateway(Organization organization, String changeType) {
        gatewayConfigurationEventService.publish(changeType, organization.getId(), null, null);
    }

    /** "fgs_" + 43 URL-safe characters (32 random bytes = 256 bit). */
    private static String generateKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return KEY_PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Same function as in the gateway (ConsumerAuthService.sha256) - they MUST match. */
    public static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 not available", exception);
        }
    }

    private static String limits(ConsumerPlan plan) {
        return "minute=" + orUnlimited(plan.getRequestsPerMinute())
                + ", day=" + orUnlimited(plan.getRequestsPerDay())
                + ", month=" + orUnlimited(plan.getRequestsPerMonth());
    }

    private static String orUnlimited(Integer value) {
        return value == null ? "unlimited" : String.valueOf(value);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
