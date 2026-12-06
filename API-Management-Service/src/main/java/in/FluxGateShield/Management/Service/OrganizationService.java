package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.OrganizationRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.OrganizationStatusRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.TenantAdminRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.TenantOrganizationRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.OrganizationResponse;
import in.FluxGateShield.Management.DTOs.ResponseDto.TenantAdminResponse;
import in.FluxGateShield.Management.Entity.ManagementUser;
import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Entity.OrganizationStatus;
import in.FluxGateShield.Management.Entity.Roles;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ManagementUserRepository;
import in.FluxGateShield.Management.Repository.OrganizationRepository;
import in.FluxGateShield.Management.Repository.RoleRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

@Service
public class OrganizationService {

    private OrganizationRepository organizationRepository;
    private ManagementUserRepository managementUserRepository;
    private RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final TenantContextService tenantContextService;
    private final AuditService auditService;
    private final GatewayConfigurationEventService gatewayConfigurationEventService;

    public OrganizationService(
            OrganizationRepository organizationRepository,
            ManagementUserRepository managementUserRepository,
            RoleRepository roleRepository,
            PasswordEncoder passwordEncoder,
            TenantContextService tenantContextService,
            AuditService auditService,
            GatewayConfigurationEventService gatewayConfigurationEventService) {
        this.organizationRepository = organizationRepository;
        this.managementUserRepository = managementUserRepository;
        this.roleRepository = roleRepository;
        this.passwordEncoder = passwordEncoder;
        this.tenantContextService = tenantContextService;
        this.auditService = auditService;
        this.gatewayConfigurationEventService = gatewayConfigurationEventService;
    }

    @Transactional
    public OrganizationResponse create(OrganizationRequest organizationRequest) {

        Long startedAt = System.nanoTime();

        checkUnique(organizationRequest.getName(), organizationRequest.getSlug(), null);

        Organization organization = new Organization();
        organization.setName(organizationRequest.getName());
        organization.setSlug(organizationRequest.getSlug());
        organization.setStatus(OrganizationStatus.PENDING);
        organization.setCreatedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());

        organizationRepository.save(organization);

        auditService.record(organization, "CREATE_ORGANIZATION",
                "ORGANIZATION",
                organization.getId().toString(), startedAt,
                "Organization created PENDING status");

        return OrganizationResponse.from(organization);
    }

    public ManagementUser getTenantAdminEntity(Long organizationId) {
        getOrganization(organizationId);
        return managementUserRepository.findByOrganizationId(organizationId)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Tenant Organization not found"));
    }

    public Organization getOrganization(Long id) {
        return organizationRepository.findByIdAndStatusNot(id, OrganizationStatus.DELETED)
                .orElseThrow(() -> new ApiException(HttpStatus.NOT_FOUND, "Organization not found"));
    }

    private void checkUnique(String name, String slug, Long currentId) {

        if (organizationRepository.existsByNameIgnoreCase(name)) {

            Organization current = currentId == null
                    ? null
                    : organizationRepository.findById(currentId).orElse(null);

            if (current == null || !current.getName().equalsIgnoreCase(name)) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "Organization name already exists"
                );
            }
        }

        if (organizationRepository.existsBySlugIgnoreCase(slug)) {

            Organization current = currentId == null
                    ? null
                    : organizationRepository.findById(currentId).orElse(null);

            if (current == null || !current.getSlug().equalsIgnoreCase(slug)) {
                throw new ApiException(
                        HttpStatus.CONFLICT,
                        "Organization slug already exists"
                );
            }
        }
    }

    @Transactional(readOnly = true)
    public List<OrganizationResponse> findAll() {
        List<OrganizationResponse> organizationResponses = new ArrayList<>();

        for (Organization organization :
                organizationRepository
                        .findAllByStatusNot
                                (OrganizationStatus.DELETED)) {
            organizationResponses.add(OrganizationResponse.from(organization));
        }
        return organizationResponses;
    }

    @Transactional(readOnly = true)
    public OrganizationResponse findById(Long id) {
        return OrganizationResponse.from(getOrganization(id));
    }

    @Transactional
    public OrganizationResponse update(Long id, OrganizationRequest organizationRequest) {
        Long startedAt = System.nanoTime();

        Organization organization = getOrganization(id);
        checkUnique(organizationRequest.getName(), organizationRequest.getSlug(), id);
        organization.setName(organizationRequest.getName());
        organization.setSlug(organizationRequest.getSlug());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "UPDATE_ORGANIZATION",
                "ORGANIZATION",
                id.toString(), startedAt,
                "Organization name and slug update");

        ////// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish("ORGANIZATION_UPDATED",
                organization.getId(), null, null);

        return OrganizationResponse.from(organization);
    }

    @Transactional
    public OrganizationResponse changeStatus(Long id, OrganizationStatusRequest organizationStatusRequest) {
        Long startedAt = System.nanoTime();
        Organization organization = getOrganization(id);

        if (organizationStatusRequest.getStatus() == OrganizationStatus.DELETED) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "use DELETED to soft-delete organization");
        }

        organization.setStatus(organizationStatusRequest.getStatus());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "CHANGE_ORGANIZATION_STATUS",
                "ORGANIZATION",
                id.toString(), startedAt,
                "status change to " + organizationStatusRequest.getStatus());

        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish("ORGANIZATION_" + organizationStatusRequest.getStatus(),
                organization.getId(), null, null);

        return OrganizationResponse.from(organization);

    }

    @Transactional
    public void delete(Long id) {
        long startedAt = System.nanoTime();

        Organization organization = getOrganization(id);
        organization.setStatus(OrganizationStatus.DELETED);
        organization.setDeletedAt(LocalDateTime.now());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "DELETE_ORGANIZATION",
                "ORGANIZATION",
                id.toString(), startedAt,
                "Organization soft-deleted");

        /// here trigger the event that will publish in the Apache Kafka
        gatewayConfigurationEventService.publish("ORGANIZATION_DELETED",
                organization.getId(), null, null);
    }

    // tenant admin CRUD -----------------------------------------------

    @Transactional
    public TenantAdminResponse createTenantAdmin(
            Long organizationId,
            TenantAdminRequest tenantAdminRequest) {
        Long startedAt = System.nanoTime();
        Organization organization = getOrganization(organizationId);

        if (managementUserRepository.findByOrganizationId(organizationId).isPresent()) {
            throw new ApiException(HttpStatus.CONFLICT, "Organization already exists");
        }

        if (managementUserRepository.existsByUsername(tenantAdminRequest.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        Roles roles = roleRepository.findByName("TENANT_ADMIN")
                .orElseThrow(() -> new ApiException
                        (HttpStatus.INTERNAL_SERVER_ERROR,
                                "TENANT_ROLE IS MISSING"));

        ManagementUser user = new ManagementUser();
        user.setOrganization(organization);
        user.setRole(roles);
        user.setUsername(tenantAdminRequest.getUsername());
        user.setPasswordHash(passwordEncoder.encode(tenantAdminRequest.getPassword()));
        user.setEnabled(tenantAdminRequest.isEnabled());
        user.setCreatedAt(LocalDateTime.now());
        user.setUpdatedAt(LocalDateTime.now());
        managementUserRepository.save(user);

        auditService.record(organization, "CREATE_TENANT_ADMIN",
                "MANAGEMENT_USER",
                user.getId().toString(), startedAt,
                "tenant administrator created");

        return TenantAdminResponse.from(user);
    }

    @Transactional(readOnly = true)
    public TenantAdminResponse getTenantAdmin(Long organizationId) {
        return TenantAdminResponse.from(getTenantAdminEntity(organizationId));
    }

    @Transactional
    public TenantAdminResponse updateTenantAdmin(Long id, TenantAdminRequest tenantAdminRequest) {
        Long startedAt = System.nanoTime();
        ManagementUser user = getTenantAdminEntity(id);

        if (!user.getUsername().equals(tenantAdminRequest.getUsername())
                && managementUserRepository.existsByUsername(tenantAdminRequest.getUsername())) {
            throw new ApiException(HttpStatus.CONFLICT, "Username already exists");
        }

        user.setUsername(tenantAdminRequest.getUsername());
        // BUG FIX (B1): the raw password was stored as the "hash" -> plaintext in the DB and login impossible.
        user.setPasswordHash(passwordEncoder.encode(tenantAdminRequest.getPassword()));
        user.setEnabled(tenantAdminRequest.isEnabled());
        user.setUpdatedAt(LocalDateTime.now());

        auditService.record(user.getOrganization(), "UPDATE_TENANT_ADMIN",
                "MANAGEMENT_USER",
                user.getId().toString(), startedAt,
                "tenant administrator updated");

        return TenantAdminResponse.from(user);
    }

    @Transactional
    public void deleteTenantAdmin(Long organizationId) {

        long startedAt = System.nanoTime();

        ManagementUser user = getTenantAdminEntity(organizationId);

        managementUserRepository.delete(user);

        auditService.record(user.getOrganization(), "DELETE_TENANT_ADMIN",
                "MANAGEMENT_USER",
                user.getId().toString(), startedAt,
                "tenant administrator deleted");
    }

    // Methods for tenant admin -------------------------------

    @Transactional(readOnly = true)
    public OrganizationResponse getOwnOrganization() {
        return OrganizationResponse.from(tenantContextService.getOrganization());
    }

    @Transactional
    public OrganizationResponse updateOwnOrganization(
            TenantOrganizationRequest tenantOrganizationRequest
    ) {
        Long startedAt = System.nanoTime();

        Organization organization = tenantContextService.getOrganization();

        if (!organization.getName().equalsIgnoreCase(tenantOrganizationRequest.getName())
                && organizationRepository.existsByNameIgnoreCase(tenantOrganizationRequest.getName())) {
            throw new ApiException(HttpStatus.CONFLICT, "Organization name already exists");
        }

        organization.setName(tenantOrganizationRequest.getName());
        organization.setUpdatedAt(LocalDateTime.now());

        auditService.record(organization, "UPDATE_OWN_ORGANIZATION",
                "ORGANIZATION",
                organization.getId().toString(), startedAt,
                "tenant update its organization name");

        return OrganizationResponse.from(organization);
    }

}
