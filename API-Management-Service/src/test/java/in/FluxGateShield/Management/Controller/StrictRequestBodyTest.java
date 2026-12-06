package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.DTOs.RequestDto.RouteRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.RouteStatusRequest;
import in.FluxGateShield.Management.DTOs.RequestDto.TenantAdminRequest;
import in.FluxGateShield.Management.Exception.GlobalExceptionHandler;
import in.FluxGateShield.Management.Service.OrganizationService;
import in.FluxGateShield.Management.Service.RouteService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.notNullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * B3 + B4 through the real controllers, bean validation and GlobalExceptionHandler (services mocked, no DB).
 * "Service never called" = no save, no version bump, no Kafka event (all of that lives in the service).
 * MockMvc's default JSON mapper does NOT fail on unknown properties (same as the application),
 * so a 400 for an unknown field proves the DTO-level fix, not a global setting.
 */
class StrictRequestBodyTest {

    private static final String VALID_ROUTE = """
            {"routeId":"a3-orders","name":"A3 Orders Route Updated","pathPattern":"/a3-org/orders/**",
             "targetBasedUrl":"http://127.0.0.1:9000","targetPathPrefix":"/orders","requestPerMinute":120,
             "responseTimeoutMs":3000,"idempotencyEnable":false,"active":true,"allowedMethods":["GET"],
             "authMode":"NONE","jwtIssuer":null,"jwtJwksUri":null,"jwtAudience":null,"jwtClientClaim":null,
             "policies":null,"headerRules":[]""";

    private final RouteService routeService = mock(RouteService.class);
    private final OrganizationService organizationService = mock(OrganizationService.class);
    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new TenantRouteController(routeService), new PlatformOrganizationController(organizationService))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    // ------------------------------------------------------------------ B3: PATCH /api/tenant/route/{id}

    @Test
    void patchWithoutActiveIs400AndChangesNothing() throws Exception {
        send(patch("/api/tenant/route/1"), "{}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Request validation failed"))
                .andExpect(jsonPath("$.errors.active").value("must not be null"))
                .andExpect(jsonPath("$.timestamp", notNullValue()));
        verifyNoInteractions(routeService);
    }

    @Test
    void patchWithNullActiveIs400() throws Exception {
        send(patch("/api/tenant/route/1"), "{\"active\":null}").andExpect(status().isBadRequest());
        verifyNoInteractions(routeService);
    }

    @Test
    void patchWithActiveTrueAndFalseStillWorks() throws Exception {
        send(patch("/api/tenant/route/1"), "{\"active\":true}").andExpect(status().isOk());
        send(patch("/api/tenant/route/2"), "{\"active\":false}").andExpect(status().isOk());

        ArgumentCaptor<RouteStatusRequest> first = ArgumentCaptor.forClass(RouteStatusRequest.class);
        verify(routeService).changeStatus(eq(1L), first.capture());
        assertThat(first.getValue().getActive()).isTrue();
        ArgumentCaptor<RouteStatusRequest> second = ArgumentCaptor.forClass(RouteStatusRequest.class);
        verify(routeService).changeStatus(eq(2L), second.capture());
        assertThat(second.getValue().getActive()).isFalse();
    }

    // ------------------------------------------------------------------ B4: unknown fields

    @Test
    void patchWithUnknownFieldIs400NamingTheField() throws Exception {
        send(patch("/api/tenant/route/1"), "{\"requestsPerMinute\":2}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.message").value("Unknown field 'requestsPerMinute'"))
                .andExpect(jsonPath("$.errors.requestsPerMinute").value("unknown field"))
                .andExpect(jsonPath("$.timestamp", notNullValue()));
        verifyNoInteractions(routeService);
    }

    @Test
    void routePostWithUnknownFieldIs400() throws Exception {
        send(post("/api/tenant/route"), VALID_ROUTE + ",\"requestsPerMinute\":2}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown field 'requestsPerMinute'"));
        verifyNoInteractions(routeService);
    }

    @Test
    void routePutWithUnknownFieldIs400() throws Exception {
        send(put("/api/tenant/route/1"), VALID_ROUTE + ",\"targetBaseUrl\":\"http://x:1\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown field 'targetBaseUrl'"))
                .andExpect(jsonPath("$.errors.targetBaseUrl").value("unknown field"));
        verifyNoInteractions(routeService);
    }

    @Test
    void validRoutePostAndPutStillWork() throws Exception {
        send(post("/api/tenant/route"), VALID_ROUTE + "}").andExpect(status().isCreated());
        send(put("/api/tenant/route/1"), VALID_ROUTE + "}").andExpect(status().isOk());

        ArgumentCaptor<RouteRequest> created = ArgumentCaptor.forClass(RouteRequest.class);
        verify(routeService).create(created.capture());
        assertThat(created.getValue().getRequestPerMinute()).isEqualTo(120);
        assertThat(created.getValue().getTargetBasedUrl()).isEqualTo("http://127.0.0.1:9000");
        verify(routeService).update(eq(1L), any(RouteRequest.class));
    }

    @Test
    void tenantAdminWithUnknownFieldIs400AndValidStillWorks() throws Exception {
        send(put("/api/platform/organization/1/tenant-admin"), "{\"username\":\"tenant-a\",\"password\":\"long-enough-1\",\"role\":\"PLATFORM_ADMIN\"}")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown field 'role'"));
        verifyNoInteractions(organizationService);

        send(put("/api/platform/organization/1/tenant-admin"), "{\"username\":\"tenant-a\",\"password\":\"long-enough-1\",\"enabled\":true}")
                .andExpect(status().isOk());
        send(post("/api/platform/organization/1/tenant-admin"), "{\"username\":\"tenant-a\",\"password\":\"long-enough-1\"}")
                .andExpect(status().isCreated());
        verify(organizationService).updateTenantAdmin(eq(1L), any(TenantAdminRequest.class));
        verify(organizationService).createTenantAdmin(eq(1L), any(TenantAdminRequest.class));
    }

    @Test
    void malformedJsonStillGivesTheGenericMessage() throws Exception {
        send(patch("/api/tenant/route/1"), "{not json")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Malformed or missing request body"));
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String body)
            throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body));
    }
}
