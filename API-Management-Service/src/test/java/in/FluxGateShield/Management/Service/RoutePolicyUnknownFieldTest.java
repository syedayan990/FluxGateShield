package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;
import in.FluxGateShield.Management.Entity.RoutePoliciesConverter;
import in.FluxGateShield.Management.Exception.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AUD-9 for the policy DTO: unknown properties in a create/update request -> 400 naming the full path; documents read
 * back from the database stay lenient (RoutePoliciesConverter). B12: CORS origins are not SSRF-checked.
 */
class RoutePolicyUnknownFieldTest {

    /** like the application's request mapper: FAIL_ON_UNKNOWN_PROPERTIES disabled (Jackson 3 / Spring Boot default) */
    private final JsonMapper requestMapper = JsonMapper.builder().build();
    private final RoutePolicyValidator validator = new RoutePolicyValidator(new TargetUrlPolicy(""));

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "{\"sneaky\":1}|policies.sneaky",
            "{\"cors\":{\"allowedOrigins\":[\"https://app.example.com\"],\"sneaky\":1}}|policies.cors.sneaky",
            "{\"loadBalancing\":{\"upstreams\":[{\"url\":\"https://93.184.216.34\",\"weight\":1,\"sneaky\":1}]}}|policies.loadBalancing.upstreams[0].sneaky",
            "{\"requestTransform\":[{\"action\":\"REMOVE_FIELD\",\"field\":\"a\",\"sneaky\":1}]}|policies.requestTransform[0].sneaky",
            "{\"retry\":{\"maxAttempts\":2,\"sneaky\":1}}|policies.retry.sneaky",
            "{\"blueGreen\":{\"blueUrl\":\"https://93.184.216.34\",\"greenUrl\":\"https://93.184.216.35\",\"active\":\"BLUE\",\"sneaky\":1}}|policies.blueGreen.sneaky"})
    void unknownPolicyFieldIs400WithPath(String json, String path) {
        RoutePolicies policies = requestMapper.readValue(json, RoutePolicies.class);
        assertThatThrownBy(() -> validator.validate(policies))
                .isInstanceOf(ApiException.class)
                .hasMessage("Unknown field '" + path + "'");
    }

    @Test
    void consoleStylePoliciesAreAccepted() {
        String json = "{\"cors\":{\"allowedOrigins\":[\"http://localhost:5173\"],\"allowedMethods\":[],\"allowedHeaders\":[],"
                + "\"exposedHeaders\":[],\"allowCredentials\":false,\"maxAgeSeconds\":600},\"ipFilter\":{\"allow\":[],\"deny\":[]},"
                + "\"waf\":{\"enabled\":true},\"limits\":{\"maxRequestBodyBytes\":1048576},"
                + "\"loadBalancing\":{\"strategy\":\"ROUND_ROBIN\",\"upstreams\":[{\"url\":\"https://93.184.216.34\",\"weight\":1}]},"
                + "\"healthCheck\":{\"path\":\"/health\",\"intervalSeconds\":10,\"unhealthyThreshold\":2},"
                + "\"circuitBreaker\":{\"enabled\":true,\"failureThreshold\":5,\"openSeconds\":30},"
                + "\"retry\":{\"maxAttempts\":2,\"backoffMs\":100,\"retryOnStatus\":[502,503,504]},\"bulkhead\":{\"maxConcurrentRequests\":50},"
                + "\"requestTransform\":[{\"action\":\"ADD_FIELD\",\"field\":\"a\",\"value\":\"b\"},{\"action\":\"RENAME_FIELD\",\"field\":\"a\",\"newName\":\"c\"}],"
                + "\"responseTransform\":[{\"action\":\"REPLACE_TEXT\",\"pattern\":\"x\",\"replacement\":\"y\"}],"
                + "\"canary\":{\"url\":\"https://93.184.216.35\",\"weightPercent\":10,\"headerName\":\"X-Canary\",\"headerValue\":\"true\"},"
                + "\"apiVersion\":\"v2\"}";
        RoutePolicies policies = requestMapper.readValue(json, RoutePolicies.class);
        assertThatCode(() -> validator.validate(policies)).doesNotThrowAnyException();
    }

    @Test
    void corsOriginOnLocalhostIsAcceptedButBackendOnLocalhostIsNot() {   // B12
        RoutePolicies cors = requestMapper.readValue("{\"cors\":{\"allowedOrigins\":[\"http://localhost:3000\"]}}", RoutePolicies.class);
        assertThatCode(() -> validator.validate(cors)).doesNotThrowAnyException();
        RoutePolicies backend = requestMapper.readValue("{\"canary\":{\"url\":\"http://localhost:9000\",\"weightPercent\":5}}", RoutePolicies.class);
        assertThatThrownBy(() -> validator.validate(backend)).isInstanceOf(ApiException.class).hasMessageContaining("canary.url");
    }

    @Test
    void storedDocumentsWithUnknownFieldsStayReadableAndAreNotRewrittenWithTrackerData() {
        RoutePoliciesConverter converter = new RoutePoliciesConverter();
        RoutePolicies stored = converter.convertToEntityAttribute(
                "{\"legacyFlag\":true,\"waf\":{\"enabled\":true,\"oldOption\":\"x\"},\"cache\":{\"ttlSeconds\":30}}");
        assertThat(stored.getWaf().isEnabled()).isTrue();
        assertThat(stored.getCache().getTtlSeconds()).isEqualTo(30);
        String written = converter.convertToDatabaseColumn(stored);
        assertThat(written).doesNotContain("unknownFieldNames").doesNotContain("legacyFlag").doesNotContain("oldOption");
    }
}
