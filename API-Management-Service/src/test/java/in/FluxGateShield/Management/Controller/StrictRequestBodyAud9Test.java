package in.FluxGateShield.Management.Controller;

import in.FluxGateShield.Management.Exception.GlobalExceptionHandler;
import in.FluxGateShield.Management.Service.ConsumerService;
import in.FluxGateShield.Management.Service.OrganizationService;
import in.FluxGateShield.Management.Service.RouteService;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.stream.Stream;

import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * AUD-9: the remaining request DTOs reject unknown fields with 400 naming the field; the exact payloads the admin
 * console sends (console.js) are still accepted. Real controllers + GlobalExceptionHandler, services mocked.
 */
class StrictRequestBodyAud9Test {

    private static final String ROUTE = "{\"routeId\":\"r1\",\"name\":\"Route one\",\"pathPattern\":\"/acme/r1/**\","
            + "\"targetBasedUrl\":\"https://93.184.216.34\",\"targetPathPrefix\":\"/\",\"requestPerMinute\":60,"
            + "\"responseTimeoutMs\":3000,\"idempotencyEnable\":false,\"active\":true,\"allowedMethods\":[\"GET\"],"
            + "\"authMode\":\"NONE\",\"jwtIssuer\":null,\"jwtJwksUri\":null,\"jwtAudience\":null,\"jwtClientClaim\":null,\"policies\":null,"
            + "\"headerRules\":[{\"direction\":\"REQUEST\",\"action\":\"ADD\",\"headerName\":\"X-A\",\"headerValue\":\"1\"%s}]}";

    private final MockMvc mvc = MockMvcBuilders
            .standaloneSetup(new TenantConsumerController(mock(ConsumerService.class)),
                    new PlatformOrganizationController(mock(OrganizationService.class)),
                    new TenantOrganizationController(mock(OrganizationService.class)),
                    new TenantRouteController(mock(RouteService.class)))
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    /** method, path, console payload (valid), name of the extra field */
    static Stream<Arguments> payloads() {
        return Stream.of(
                Arguments.of("POST", "/api/tenant/plans", "{\"name\":\"Gold\",\"description\":null,\"requestsPerMinute\":60,\"requestsPerDay\":null,\"requestsPerMonth\":null%s}"),
                Arguments.of("PUT", "/api/tenant/plans/1", "{\"name\":\"Gold\",\"description\":\"d\",\"requestsPerMinute\":null,\"requestsPerDay\":1000,\"requestsPerMonth\":null%s}"),
                Arguments.of("POST", "/api/tenant/consumers", "{\"name\":\"shop\",\"description\":null,\"planId\":1,\"jwtClientId\":null,\"enabled\":true%s}"),
                Arguments.of("PUT", "/api/tenant/consumers/1", "{\"name\":\"shop\",\"description\":\"d\",\"planId\":1,\"jwtClientId\":\"c1\",\"enabled\":false%s}"),
                Arguments.of("POST", "/api/tenant/consumers/1/keys", "{\"label\":null,\"expiresInDays\":30%s}"),
                Arguments.of("POST", "/api/platform/organization", "{\"name\":\"Acme Corp\",\"slug\":\"acme-corp\"%s}"),
                Arguments.of("PUT", "/api/platform/organization/1", "{\"name\":\"Acme Corp\",\"slug\":\"acme-corp\"%s}"),
                Arguments.of("PATCH", "/api/platform/organization/1/status", "{\"status\":\"ACTIVE\"%s}"),
                Arguments.of("PUT", "/api/tenant/organization", "{\"name\":\"Acme Corp\"%s}"),
                Arguments.of("POST", "/api/tenant/route", ROUTE));
    }

    @ParameterizedTest(name = "{0} {1} console payload accepted")
    @MethodSource("payloads")
    void consolePayloadIsAccepted(String method, String path, String template) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON).content(String.format(template, "")))
                .andExpect(status().is2xxSuccessful());
    }

    @ParameterizedTest(name = "{0} {1} unknown field rejected")
    @MethodSource("payloads")
    void unknownFieldIs400NamingTheField(String method, String path, String template) throws Exception {
        mvc.perform(request(HttpMethod.valueOf(method), path).contentType(MediaType.APPLICATION_JSON)
                        .content(String.format(template, ",\"sneakyField\":1")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.message").value("Unknown field 'sneakyField'"))
                .andExpect(jsonPath("$.errors.sneakyField").value("unknown field"));
    }
}
