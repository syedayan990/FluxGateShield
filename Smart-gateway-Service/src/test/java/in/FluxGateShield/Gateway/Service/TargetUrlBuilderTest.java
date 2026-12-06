package in.FluxGateShield.Gateway.Service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Pure unit test: no Spring, no Redis, runs in milliseconds. */
class TargetUrlBuilderTest {

    @Test
    void stripsRoutePrefixAndAddsTargetPrefix() {
        String url = TargetUrlBuilder.build("http://localhost:9000", "/api/v1/orders",
                "/acme/orders", "/acme/orders/42/items", "page=2");
        assertEquals("http://localhost:9000/api/v1/orders/42/items?page=2", url);
    }

    @Test
    void handlesTrailingSlashes() {
        String url = TargetUrlBuilder.build("http://localhost:9000/", "/v1/",
                "/acme/orders", "/acme/orders/", null);
        assertEquals("http://localhost:9000/v1", url);
    }

    @Test
    void catchAllRouteForwardsWholePath() {
        String url = TargetUrlBuilder.build("http://host:1", "", "", "/x/y", "");
        assertEquals("http://host:1/x/y", url);
    }

    @Test
    void emptyPathBecomesSlash() {
        String url = TargetUrlBuilder.build("http://host:1", "/", "/acme/health", "/acme/health", null);
        assertEquals("http://host:1/", url);
    }
}
