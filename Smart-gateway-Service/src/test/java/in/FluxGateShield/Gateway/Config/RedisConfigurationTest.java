package in.FluxGateShield.Gateway.Config;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.data.redis.autoconfigure.DataRedisAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;

import java.io.IOException;
import java.time.Duration;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Binds the REAL spring.data.redis.* lines of application.properties through Spring Boot's Redis
 * auto-configuration and checks both deployment styles:
 * <ul>
 *   <li>gateway on the host (no variables)  -> localhost:6379, db 0, no password</li>
 *   <li>gateway in Docker (compose sets FLUXGATESHIELD_REDIS_HOST=redis) -> redis:6379</li>
 * </ul>
 * Only the spring.data.redis.* lines are loaded (not the whole file through config data), so no .env file
 * is ever imported by this test.
 */
class RedisConfigurationTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withConfiguration(AutoConfigurations.of(DataRedisAutoConfiguration.class))
            .withInitializer(context -> context.getEnvironment().getPropertySources()
                    .addLast(new PropertiesPropertySource("application.properties[spring.data.redis]", redisLines())));

    @Test
    void hostRunDefaultsToLocalhostWithoutPassword() {
        runner.run(context -> {
            LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
            assertEquals("localhost", factory.getHostName());
            assertEquals(6379, factory.getPort());
            assertEquals(0, factory.getDatabase());
            assertFalse(factory.getStandaloneConfiguration().getPassword().isPresent());
            assertEquals(Duration.ofSeconds(2), factory.getClientConfiguration().getCommandTimeout());
        });
    }

    @Test
    void dockerRunUsesComposeServiceHostname() {
        runner.withPropertyValues("FLUXGATESHIELD_REDIS_HOST=redis").run(context -> {
            LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
            assertEquals("redis", factory.getHostName());
            assertEquals(6379, factory.getPort());
        });
    }

    @Test
    void isolatedTestSettingsBindPasswordPortAndDatabase() {
        runner.withPropertyValues(
                "FLUXGATESHIELD_REDIS_HOST=127.0.0.1",
                "FLUXGATESHIELD_REDIS_PORT=6380",
                "FLUXGATESHIELD_REDIS_PASSWORD=test-only-value",
                "spring.data.redis.database=15").run(context -> {
            LettuceConnectionFactory factory = context.getBean(LettuceConnectionFactory.class);
            assertEquals("127.0.0.1", factory.getHostName());
            assertEquals(6380, factory.getPort());
            assertEquals(15, factory.getDatabase());
            assertTrue(factory.getStandaloneConfiguration().getPassword().isPresent());
            assertArrayEquals("test-only-value".toCharArray(), factory.getStandaloneConfiguration().getPassword().get());
        });
    }

    private static Properties redisLines() {
        try {
            Properties all = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
            Properties redis = new Properties();
            all.stringPropertyNames().stream()
                    .filter(name -> name.startsWith("spring.data.redis."))
                    .forEach(name -> redis.setProperty(name, all.getProperty(name)));
            if (redis.isEmpty()) {
                throw new IllegalStateException("no spring.data.redis.* lines found in application.properties");
            }
            return redis;
        } catch (IOException exception) {
            throw new IllegalStateException(exception);
        }
    }
}
