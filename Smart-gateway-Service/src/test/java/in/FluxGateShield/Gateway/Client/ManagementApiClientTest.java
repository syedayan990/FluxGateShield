package in.FluxGateShield.Gateway.Client;

import com.sun.net.httpserver.HttpServer;
import in.FluxGateShield.Gateway.DTOs.GatewayRoute;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * AUD-6: an empty / JSON-null response body from Management must FAIL (so the loader keeps the last good
 * configuration); a real JSON [] is valid. Real RestClient against a local JDK HttpServer - no mocks of Spring.
 */
class ManagementApiClientTest {

    private static final String LOGIN = "{\"token\":\"test-token\",\"tokenType\":\"Bearer\",\"userId\":1,"
            + "\"expireInSeconds\":3600,\"role\":\"GATEWAY_SERVICE\",\"organizationId\":null}";
    private static final String ONE_ROUTE = "[{\"id\":1,\"organizationId\":6,\"routeId\":\"r1\",\"pathPattern\":\"/acme/x/**\","
            + "\"targetBaseUrl\":\"https://93.184.216.34\",\"active\":true,\"allowedMethods\":[\"GET\"],\"headerRules\":[]}]";

    private final AtomicReference<String> routesBody = new AtomicReference<>("[]");
    private final AtomicReference<String> consumersBody = new AtomicReference<>("[]");
    private HttpServer server;
    private ManagementApiClient client;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/api/auth/login", exchange -> respond(exchange, LOGIN));
        server.createContext("/api/gateway/routes", exchange -> respond(exchange, routesBody.get()));
        server.createContext("/api/gateway/consumers", exchange -> respond(exchange, consumersBody.get()));
        server.start();
        client = new ManagementApiClient("http://127.0.0.1:" + server.getAddress().getPort(), "gateway-service", "test-only", 2000);
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void emptyRoutesBodyIsAFailure() {
        routesBody.set("");
        assertThatThrownBy(() -> client.fetchActiveRoutes())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no route list");
    }

    @Test
    void jsonNullRoutesBodyIsAFailure() {
        routesBody.set("null");
        assertThatThrownBy(() -> client.fetchActiveRoutes()).isInstanceOf(IllegalStateException.class);
    }

    @Test
    void jsonEmptyArrayIsAValidEmptyRouteList() {
        routesBody.set("[]");
        assertThat(client.fetchActiveRoutes()).isEmpty();
    }

    @Test
    void routesAreParsed() {
        routesBody.set(ONE_ROUTE);
        List<GatewayRoute> routes = client.fetchActiveRoutes();
        assertThat(routes).hasSize(1);
        assertThat(routes.get(0).getRouteId()).isEqualTo("r1");
    }

    @Test
    void emptyConsumersBodyIsAFailureButEmptyArrayIsValid() {
        consumersBody.set("");
        assertThatThrownBy(() -> client.fetchConsumers()).isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("no consumer list");
        consumersBody.set("[]");
        assertThat(client.fetchConsumers()).isEmpty();
    }

    private static void respond(com.sun.net.httpserver.HttpExchange exchange, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(200, bytes.length == 0 ? -1 : bytes.length);
        if (bytes.length > 0) {
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        }
        exchange.close();
    }
}
