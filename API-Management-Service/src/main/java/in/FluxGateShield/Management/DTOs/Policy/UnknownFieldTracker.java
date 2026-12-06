package in.FluxGateShield.Management.DTOs.Policy;

import com.fasterxml.jackson.annotation.JsonAnySetter;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * AUD-9: base class of RoutePolicies and its sections. Unknown JSON properties are only REMEMBERED here (not thrown),
 * because the same classes are also read back from the database (RoutePoliciesConverter, lenient on purpose - old
 * stored documents must stay readable). RoutePolicyValidator, which runs only for route create/update requests,
 * rejects any remembered name with 400 "Unknown field 'policies.…'".
 * Not serialized: no getter-style accessor, private field.
 */
public abstract class UnknownFieldTracker {

    private final transient Set<String> unknownFieldNames = new LinkedHashSet<>();

    @JsonAnySetter
    void rememberUnknownField(String name, Object value) {
        unknownFieldNames.add(name);
    }

    public Set<String> unknownFieldNames() {
        return Collections.unmodifiableSet(unknownFieldNames);
    }
}
