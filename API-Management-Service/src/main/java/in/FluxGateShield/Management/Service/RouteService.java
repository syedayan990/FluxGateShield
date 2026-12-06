package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.HeaderRuleRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.RouteRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.RouteStatusRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.AuditRecordResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.RouteResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.RouteVersionResponse;
import in.FluxGateShield.Management.Entity.*;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ApiRouteRepository;
import in.FluxGateShield.Management.Repository.ControlPlaneAuditRecordRepository;
import in.FluxGateShield.Management.Repository.RouteConfigurationVersionRepository;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.time.LocalDateTime;
import java.util.*;

@Service
public class RouteService {

    private final ApiRouteRepository apiRouteRepository;
    private final TenantContextService tenantContextService;
    private final ObjectMapper objectMapper;
    private final RouteConfigurationVersionRepository routeConfigurationVersionRepository;
    private final AuditService auditService;
    private final ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository;
    private final GatewayConfigurationEventService gatewayConfigurationEventService;
    private final RoutePolicyValidator routePolicyValidator;   // NEW

    public RouteService
            (ApiRouteRepository apiRouteRepository,
             TenantContextService tenantContextService,
             ObjectMapper objectMapper,
             RouteConfigurationVersionRepository routeConfigurationVersionRepository,
             AuditService auditService,
             ControlPlaneAuditRecordRepository controlPlaneAuditRecordRepository,
             GatewayConfigurationEventService gatewayConfigurationEventService,
             RoutePolicyValidator routePolicyValidator) {
        this.apiRouteRepository = apiRouteRepository;
        this.tenantContextService = tenantContextService;
        this.objectMapper = objectMapper;
        this.routeConfigurationVersionRepository = routeConfigurationVersionRepository;
        this.auditService = auditService;
        this.controlPlaneAuditRecordRepository = controlPlaneAuditRecordRepository;
        this.gatewayConfigurationEventService = gatewayConfigurationEventService;
        this.routePolicyValidator = routePolicyValidator;
    }

    @Transactional
    public RouteResponse create(RouteRequest routeRequest) {

        Long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        validate(routeRequest, organization);

        if (apiRouteRepository.existsByOrganizationIdAndRouteId
                (organization.getId(), routeRequest.getRouteId())) {
            throw new ApiException(HttpStatus.CONFLICT,
                    "Route ID already exists for organization");
        }

        ApiRoutes apiRoute = new ApiRoutes();
        apiRoute.setOrganization(organization);
        apiRoute.setConfigurationVersion(1L);
        apiRoute.setCreatedAt(LocalDateTime.now());
        apply(apiRoute, routeRequest);
        apiRouteRepository.save(apiRoute);

        saveVersion(apiRoute, "CREATED");

        auditService.record(organization, "CREATE_ROUTE",
                "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "route configuration version 1 created");

        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish("CREATED",
                organization.getId(), apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion());

        return RouteResponse.from(apiRoute);
    }

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllForTenant() {
        Organization organization = tenantContextService.getOrganization();
        return toResponse(apiRouteRepository.findAllByOrganizationId(organization.getId()));
    }

    @Transactional(readOnly = true)
    public RouteResponse findById(Long id) {
        Organization organization = tenantContextService.getOrganization();
        return RouteResponse.from(getOwnedRoute(id, organization.getId()));
    }

    @Transactional
    public RouteResponse update(Long id, RouteRequest routeRequest) {

        Long startedAt = System.nanoTime();

        Organization organization = tenantContextService.getOrganization();
        ApiRoutes apiRoute = getOwnedRoute(id, organization.getId());

        if (!apiRoute.getRouteId().equals(routeRequest.getRouteId())) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Route ID can not be changed");
        }
        validate(routeRequest, organization);

        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);

        apply(apiRoute, routeRequest);

        saveVersion(apiRoute, "UPDATED");

        auditService.record(organization, "UPDATE_ROUTE",
                "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "route configuration version " + apiRoute.getConfigurationVersion() + "created");


        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish(
                "UPDATE",
                organization.getId(),
                apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion()
        );

        return RouteResponse.from(apiRoute);
    }

    @Transactional
    public RouteResponse changeStatus(
            Long id, RouteStatusRequest routeStatusRequest) {
        Long startedAt = System.nanoTime();
        Organization organization = tenantContextService.getOrganization();
        ApiRoutes apiRoute = getOwnedRoute(id, organization.getId());
        apiRoute.setActive(routeStatusRequest.getActive());
        apiRoute.setConfigurationVersion(apiRoute.getConfigurationVersion() + 1);
        apiRoute.setUpdatedAt(LocalDateTime.now());

        String changeType = routeStatusRequest.getActive() ? "ACTIVE" : "DEACTIVATE";
        saveVersion(apiRoute, changeType);

        auditService.record(organization, "CHANGE_ROUTE_STATUS",
                "API_ROUTE",
                apiRoute.getRouteId(), startedAt,
                "route Status change");

        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish(
                changeType,
                organization.getId(),
                apiRoute.getRouteId(),
                apiRoute.getConfigurationVersion()
        );

        return RouteResponse.from(apiRoute);
    }

    @Transactional
    public void delete(Long id) {
        Long startedAt = System.nanoTime();

        Organization organization = tenantContextService.getOrganization();
        ApiRoutes apiRoutes = getOwnedRoute(id, organization.getId());
        apiRoutes.setConfigurationVersion(apiRoutes.getConfigurationVersion() + 1);
        apiRoutes.setUpdatedAt(LocalDateTime.now());

        // BUG FIX (V1): route_configuration_versions has FK fk_route_version_route -> api_routes, so saving a
        // "DELETED" version and then deleting the route ALWAYS failed (FK violation -> 500). The version rows of
        // this route are removed in the same transaction instead (the audit record below keeps the deletion);
        // this also lets the same routeId be created again later without a version-number clash.
        routeConfigurationVersionRepository.deleteByOrganizationIdAndRouteId(organization.getId(), apiRoutes.getRouteId());

        auditService.record(organization, "DELETED_ROUTE",
                "API_ROUTE",
                apiRoutes.getRouteId(), startedAt,
                "route configuration version 1 deleted");


        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish("DELETED", organization.getId(),
                apiRoutes.getRouteId(), apiRoutes.getConfigurationVersion());

        apiRouteRepository.delete(apiRoutes);

    }

    private ApiRoutes getOwnedRoute(Long id, Long organizationId) {

        return apiRouteRepository
                .findByIdAndOrganizationId(id, organizationId)
                .orElseThrow(() -> new ApiException(
                        HttpStatus.NOT_FOUND,
                        "Route not found"
                ));
    }

    private void apply(ApiRoutes apiRoute, RouteRequest routeRequest) {
        apiRoute.setRouteId(routeRequest.getRouteId());
        apiRoute.setName(routeRequest.getName());
        apiRoute.setPathPattern(routeRequest.getPathPattern());
        apiRoute.setTargetBasedUrl(routeRequest.getTargetBasedUrl());
        apiRoute.setTargetPathPrefix(routeRequest.getTargetPathPrefix());
        apiRoute.setRequestPerMinute(routeRequest.getRequestPerMinute());
        apiRoute.setResponseTimeoutMs(routeRequest.getResponseTimeoutMs());
        apiRoute.setIdempotencyEnable(routeRequest.isIdempotencyEnable());
        apiRoute.setActive(routeRequest.isActive());
        apiRoute.setUpdatedAt(LocalDateTime.now());
        // AUD-12: createdAt is set once in create(); apply() also runs on update and overwrote it (verified at runtime)
        apiRoute.setAllowedMethods(normalizeMethods(routeRequest.getAllowedMethods()));

        // NEW: advanced policies (validated in validate()), stored as JSON
        apiRoute.setAdvancedPolicies(routeRequest.getPolicies());

        // NEW: consumer authentication (validated in validate())
        RouteAuthMode authMode = parseAuthMode(routeRequest.getAuthMode());
        apiRoute.setAuthMode(authMode);
        if (authMode.usesJwt()) {
            apiRoute.setJwtIssuer(routeRequest.getJwtIssuer().trim());
            apiRoute.setJwtJwksUri(routeRequest.getJwtJwksUri().trim());
            apiRoute.setJwtAudience(blankToNull(routeRequest.getJwtAudience()));
            String claim = blankToNull(routeRequest.getJwtClientClaim());
            apiRoute.setJwtClientClaim(claim == null ? "azp" : claim);
        } else {
            apiRoute.setJwtIssuer(null);
            apiRoute.setJwtJwksUri(null);
            apiRoute.setJwtAudience(null);
            apiRoute.setJwtClientClaim(null);
        }

        apiRoute.getHeaderRules().clear();
        for (HeaderRuleRequest headerRuleRequest : routeRequest.getHeaderRules()) {
            RouteHeaderRule rule = new RouteHeaderRule();
            rule.setRoutes(apiRoute);
            rule.setDirection(headerRuleRequest.getDirection().toUpperCase(Locale.ENGLISH));
            rule.setAction(headerRuleRequest.getAction().toUpperCase(Locale.ENGLISH));
            rule.setHeaderName(headerRuleRequest.getHeaderName());
            rule.setHeaderValue(headerRuleRequest.getHeaderValue());
            rule.setCreatedAt(LocalDateTime.now());
            rule.setUpdatedAt(LocalDateTime.now());
            apiRoute.getHeaderRules().add(rule);
        }
    }

    /// here we validate the path of request that request has right past or not
    private void validate(RouteRequest routeRequest, Organization organization) {
        String tenantPrefix = "/" + organization.getSlug() + "/";

        if (!routeRequest.getPathPattern().startsWith(tenantPrefix)) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "Path pattern must start with " + tenantPrefix);
        }

        if (!routeRequest.getTargetPathPrefix().startsWith("/")) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "targetPathPrefix must start with /");
        }

        try {
            URI uri = URI.create(routeRequest.getTargetBasedUrl());
            if (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme())) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "targetBasedUrl must be a valid http or https URL");
        }
        // SECURITY FIX (B8, SSRF): no private / loopback / link-local / internal targets (unless allowlisted)
        routePolicyValidator.validateTarget("targetBasedUrl", routeRequest.getTargetBasedUrl());

        normalizeMethods(routeRequest.getAllowedMethods());

        // NEW: advanced policies (CORS, IP filter, load balancing, ...)
        routePolicyValidator.validate(routeRequest.getPolicies());

        // NEW: consumer authentication settings
        // AUD-7: a missing authMode silently became NONE (= public route); it must be stated explicitly
        if (routeRequest.getAuthMode() == null || routeRequest.getAuthMode().isBlank()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "authMode is required (NONE, API_KEY, JWT, API_KEY_OR_JWT)");
        }
        RouteAuthMode authMode = parseAuthMode(routeRequest.getAuthMode());
        if (authMode.usesJwt()) {
            if (routeRequest.getJwtIssuer() == null || routeRequest.getJwtIssuer().isBlank()) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "jwtIssuer is required when authMode is " + authMode);
            }
            try {
                URI jwks = URI.create(routeRequest.getJwtJwksUri() == null ? "" : routeRequest.getJwtJwksUri().trim());
                if ((!"https".equalsIgnoreCase(jwks.getScheme()) && !"http".equalsIgnoreCase(jwks.getScheme()))
                        || jwks.getHost() == null) {
                    throw new IllegalArgumentException();
                }
            } catch (IllegalArgumentException exception) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "jwtJwksUri must be a valid http(s) URL when authMode is " + authMode);
            }
            // SECURITY FIX (B8, SSRF): the gateway downloads the JWKS -> same rule as targets
            routePolicyValidator.validateTarget("jwtJwksUri", routeRequest.getJwtJwksUri().trim());
        }

        for (HeaderRuleRequest headerRule : routeRequest.getHeaderRules()) {
            String direction = headerRule.getDirection().toUpperCase(Locale.ENGLISH);
            String action = headerRule.getAction().toUpperCase(Locale.ENGLISH);
            if (!"REQUEST".equals(direction) && !"RESPONSE".equals(direction)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Header direction must be REQUEST or RESPONSE");
            }

            if (!"ADD".equals(action) && !"REMOVE".equals(action)) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Header action must be ADD or REMOVE");
            }

            if ("ADD".equals(action) &&
                    (headerRule.getHeaderValue() == null ||
                            headerRule.getHeaderValue().trim().isEmpty())) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "ADD header rule require headerValue");
            }
        }

    }

    private RouteAuthMode parseAuthMode(String value) {
        if (value == null || value.isBlank()) {
            return RouteAuthMode.NONE;
        }
        try {
            return RouteAuthMode.valueOf(value.trim().toUpperCase(Locale.ENGLISH));
        } catch (IllegalArgumentException exception) {
            throw new ApiException(HttpStatus.BAD_REQUEST,
                    "authMode must be NONE, API_KEY, JWT or API_KEY_OR_JWT");
        }
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private Set<String> normalizeMethods(Set<String> allowedMethods) {
        Set<String> normalizedMethods = new HashSet<>();
        for (String allowedMethod : allowedMethods) {
            String value = allowedMethod.toUpperCase(Locale.ENGLISH);
            try {
                HttpMethod.valueOf(value);
            } catch (IllegalArgumentException exception) {
                throw new ApiException(HttpStatus.BAD_REQUEST,
                        "Unsupported HTTP method: " + allowedMethod);
            }
            normalizedMethods.add(value);
        }
        return normalizedMethods;
    }

    private List<RouteResponse> toResponse(List<ApiRoutes> apiRoutes) {
        List<RouteResponse> routeResponses = new ArrayList<>();
        for (ApiRoutes apiRoute : apiRoutes) {
            routeResponses.add(RouteResponse.from(apiRoute));
        }
        return routeResponses;
    }

    /// GATEWAY METHODS

    @Transactional(readOnly = true)
    public List<RouteResponse> findAllActiveForGateway() {
        return toResponse(
                apiRouteRepository.findAllByActiveTrueAndOrganizationStatus(
                        OrganizationStatus.ACTIVE
                )
        );
    }

    private void saveVersion(ApiRoutes apiRoute, String changeType) {
        RouteConfigurationVersion version = new RouteConfigurationVersion();
        version.setOrganization(apiRoute.getOrganization());
        version.setRouteId(apiRoute.getRouteId());
        version.setVersionNumber(apiRoute.getConfigurationVersion());
        version.setChangeType(changeType);
        version.setConfigurationSnapshot(objectMapper.writeValueAsString(RouteResponse.from(apiRoute)));
        version.setCreatedAt(LocalDateTime.now());
        routeConfigurationVersionRepository.save(version);
    }

    @Transactional(readOnly = true)
    public List<RouteVersionResponse> getVersion(String routeId) {

        Organization organization = tenantContextService.getOrganization();

        List<RouteVersionResponse> routeVersionResponses = new ArrayList<>();
        List<RouteConfigurationVersion> routeConfigurationVersions = routeConfigurationVersionRepository
                .findAllByOrganizationIdAndRouteIdOrderByVersionNumberDesc(organization.getId(), routeId);

        for (RouteConfigurationVersion routeConfigurationVersion : routeConfigurationVersions) {
            routeVersionResponses.add(RouteVersionResponse.from(routeConfigurationVersion));
        }
        return routeVersionResponses;
    }

    @Transactional(readOnly = true)
    public List<AuditRecordResponse> getAuditRecords() {

        Organization organization = tenantContextService.getOrganization();

        List<AuditRecordResponse> response = new ArrayList<>();

        List<ControlPlaneAuditRecord> records = controlPlaneAuditRecordRepository
                .findAllByOrganizationIdOrderByCreatedAtDesc(organization.getId());

        for (ControlPlaneAuditRecord record : records) {
            response.add(AuditRecordResponse.from(record));
        }

        return response;
    }

}
