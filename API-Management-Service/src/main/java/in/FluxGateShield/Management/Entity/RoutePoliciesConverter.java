package in.FluxGateShield.Management.Entity;

import in.FluxGateShield.Management.DTOs.Policy.RoutePolicies;
import jakarta.persistence.AttributeConverter;
import jakarta.persistence.Converter;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * NEW - stores the RoutePolicies object as JSON text in api_routes.advanced_policies (and reads it back).
 * One JSON column instead of ~40 new columns: adding a policy later needs no database migration.
 */
@Converter
public class RoutePoliciesConverter implements AttributeConverter<RoutePolicies, String> {

    private static final JsonMapper JSON = JsonMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    @Override
    public String convertToDatabaseColumn(RoutePolicies policies) {
        return policies == null ? null : JSON.writeValueAsString(policies);
    }

    @Override
    public RoutePolicies convertToEntityAttribute(String json) {
        return json == null || json.isBlank() ? null : JSON.readValue(json, RoutePolicies.class);
    }
}
