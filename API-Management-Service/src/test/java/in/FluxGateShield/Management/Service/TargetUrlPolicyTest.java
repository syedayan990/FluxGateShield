package in.FluxGateShield.Management.Service;

import in.FluxGateShield.Management.Exception.ApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** B8 (SSRF): route targets must be public unless explicitly allowlisted. IP literals only - no DNS needed. */
class TargetUrlPolicyTest {

    private final TargetUrlPolicy strict = new TargetUrlPolicy("");
    private final TargetUrlPolicy dev = new TargetUrlPolicy(" host.docker.internal:9000 , 127.0.0.1:9000 ");

    @ParameterizedTest
    @ValueSource(strings = {
            "http://127.0.0.1:8081", "http://127.8.9.10", "http://10.0.0.5", "http://172.16.0.1", "http://172.31.255.255",
            "http://192.168.1.1", "http://169.254.169.254/latest/meta-data/", "http://0.0.0.0", "http://100.64.0.1",
            "http://224.0.0.1", "http://255.255.255.255", "http://[::1]:8080", "http://[fd00::1]", "http://[fe80::1]",
            "http://[::ffff:127.0.0.1]", "http://localhost:8080", "http://api.localhost", "http://printer.local",
            "http://host.docker.internal:9000", "http://metadata.google.internal", "http://api-management:8081",
            "http://redis:6379", "http://mysql:3306", "http://kafka:29092", "https://mongo"})
    void rejectsNonPublicTargets(String url) {
        assertThatThrownBy(() -> strict.check("targetBasedUrl", url))
                .isInstanceOf(ApiException.class)
                .satisfies(e -> assertThat(((ApiException) e).getStatus()).isEqualTo(HttpStatus.BAD_REQUEST))
                .hasMessageStartingWith("targetBasedUrl ");
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://93.184.216.34/anything", "http://8.8.8.8", "https://[2606:4700:4700::1111]", "http://172.32.0.1"})
    void acceptsPublicAddresses(String url) {
        assertThatCode(() -> strict.check("targetBasedUrl", url)).doesNotThrowAnyException();
    }

    @Test
    void allowlistIsExactHostAndPort() {
        assertThatCode(() -> dev.check("targetBasedUrl", "http://host.docker.internal:9000")).doesNotThrowAnyException();
        assertThatCode(() -> dev.check("targetBasedUrl", "http://127.0.0.1:9000/anything")).doesNotThrowAnyException();
        assertThatThrownBy(() -> dev.check("targetBasedUrl", "http://host.docker.internal:8081")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> dev.check("targetBasedUrl", "http://127.0.0.1:8081")).isInstanceOf(ApiException.class);
    }

    @Test
    void rejectsBadSchemesAndCredentials() {
        assertThatThrownBy(() -> strict.check("targetBasedUrl", "file:///etc/passwd")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> strict.check("targetBasedUrl", "gopher://8.8.8.8")).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> strict.check("targetBasedUrl", "http://user:pw@8.8.8.8")).isInstanceOf(ApiException.class)
                .hasMessageContaining("credentials");
    }

    @Test
    void policyUrlsAreCheckedToo() {
        RoutePolicyValidator validator = new RoutePolicyValidator(strict);
        assertThatThrownBy(() -> validator.validateTarget("jwtJwksUri", "http://169.254.169.254/jwks"))
                .isInstanceOf(ApiException.class);
    }
}
