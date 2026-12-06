package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.RequestDto.RouteRequest;
import in.FluxGateShield.Management.DTOs.ResponseDto.RouteResponse;
import in.FluxGateShield.Management.Entity.ApiRoutes;
import in.FluxGateShield.Management.Entity.Organization;
import in.FluxGateShield.Management.Event.GatewayConfigurationEventService;
import in.FluxGateShield.Management.Exception.ApiException;
import in.FluxGateShield.Management.Repository.ApiRouteRepository;
import in.FluxGateShield.Management.Repository.ControlPlaneAuditRecordRepository;
import in.FluxGateShield.Management.Repository.RouteConfigurationVersionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** AUD-7 (authMode required) and AUD-12 (createdAt kept on update) through the real RouteService. */
class RouteServiceAuthModeAndCreatedAtTest {

    private final ApiRouteRepository routes = mock(ApiRouteRepository.class);
    private final TenantContextService tenant = mock(TenantContextService.class);
    private final RouteService service = new RouteService(routes, tenant, JsonMapper.builder().build(),
            mock(RouteConfigurationVersionRepository.class), mock(AuditService.class),
            mock(ControlPlaneAuditRecordRepository.class), mock(GatewayConfigurationEventService.class),
            new RoutePolicyValidator(new TargetUrlPolicy("")));
    private final Organization organization = new Organization();

    @BeforeEach
    void setUp() {
        organization.setId(6L);
        organization.setSlug("acme");
        when(tenant.getOrganization()).thenReturn(organization);
        when(routes.existsByOrganizationIdAndRouteId(anyLong(), anyString())).thenReturn(false);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void missingOrBlankAuthModeIs400(String authMode) {
        RouteRequest request = request(authMode);
        assertThatThrownBy(() -> service.create(request))
                .isInstanceOf(ApiException.class)
                .hasMessage("authMode is required (NONE, API_KEY, JWT, API_KEY_OR_JWT)")
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST));
    }

    @Test
    void explicitNoneIsStillAccepted() {
        RouteResponse created = service.create(request("NONE"));
        assertThat(created.getAuthMode()).isEqualTo("NONE");
        assertThat(created.getCreatedAt()).isNotNull();
    }

    @Test
    void updateKeepsTheOriginalCreatedAt() {
        LocalDateTime original = LocalDateTime.of(2026, 12, 6, 17, 36, 58);
        ApiRoutes stored = new ApiRoutes();
        stored.setId(5L);
        stored.setOrganization(organization);
        stored.setRouteId("orders");
        stored.setConfigurationVersion(1L);
        stored.setCreatedAt(original);
        stored.setUpdatedAt(original);
        when(routes.findByIdAndOrganizationId(5L, 6L)).thenReturn(Optional.of(stored));

        RouteResponse updated = service.update(5L, request("NONE"));

        assertThat(updated.getCreatedAt()).isEqualTo(original);
        assertThat(updated.getUpdatedAt()).isAfter(original);
        assertThat(updated.getConfigurationVersion()).isEqualTo(2L);
    }

    private static RouteRequest request(String authMode) {
        RouteRequest request = new RouteRequest();
        request.setRouteId("orders");
        request.setName("Orders API");
        request.setPathPattern("/acme/orders/**");
        request.setTargetBasedUrl("https://93.184.216.34");
        request.setTargetPathPrefix("/orders");
        request.setRequestPerMinute(60);
        request.setResponseTimeoutMs(3000);
        request.setActive(true);
        request.setAllowedMethods(Set.of("GET"));
        request.setAuthMode(authMode);
        request.setHeaderRules(new ArrayList<>());
        return request;
    }
}
