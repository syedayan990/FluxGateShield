package in.FluxGateShield.Gateway.Config;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ssl.SslBundles;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * NEW - ONE shared HTTP client for everything the gateway sends to backends
 * (proxying in ProxyService + active health checks in UpstreamHealthChecker).
 * <p>
 * HTTPS / mTLS to backends: set gateway.proxy.ssl-bundle to the name of a Spring SSL bundle.
 * The bundle's trust store decides which backend certificates are trusted, its key store holds the
 * gateway's CLIENT certificate (that is the "m" in mTLS). See application-upstream-mtls.properties.
 * Without a bundle the JDK default trust store is used (normal public HTTPS works out of the box).
 */
@Slf4j
@Configuration
public class UpstreamHttpClientConfig {

    @Bean
    public HttpClient upstreamHttpClient(@Value("${gateway.proxy.connect-timeout-ms:3000}") int connectTimeoutMs,
                                         @Value("${gateway.proxy.ssl-bundle:}") String sslBundleName,
                                         ObjectProvider<SslBundles> sslBundles) {
        HttpClient.Builder builder = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(connectTimeoutMs))
                .followRedirects(HttpClient.Redirect.NEVER)   // redirects go back to the client as-is
                .version(HttpClient.Version.HTTP_1_1);
        if (sslBundleName != null && !sslBundleName.isBlank()) {
            SslBundles bundles = sslBundles.getIfAvailable();
            if (bundles == null) {
                throw new IllegalStateException("gateway.proxy.ssl-bundle is set but no SSL bundles are configured");
            }
            builder.sslContext(bundles.getBundle(sslBundleName).createSslContext());
            log.info("Upstream HTTP client uses SSL bundle '{}' (HTTPS / mTLS to backends)", sslBundleName);
        }
        return builder.build();
    }
}
