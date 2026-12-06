package in.FluxGateShield.Gateway.Config;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.config.ConfigException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Effective producer configuration of the auto-configured ProducerFactory / KafkaTemplate that
 * TrafficEventPublisher uses. Uses the real spring.kafka.producer.* lines of application.properties
 * and the HA environment variables of compose.kafka-ha-apps.yaml (bound through a real system-environment
 * property source). No producer is created and nothing connects to Kafka.
 */
class KafkaProducerReliabilityTest {

    /** Same values as x-kafka-ha-producer-env in compose.kafka-ha-apps.yaml. */
    private static final Map<String, Object> HA_ENV = Map.of(
            "SPRING_KAFKA_PRODUCER_ACKS", "all",
            "SPRING_KAFKA_PRODUCER_PROPERTIES_ENABLE_IDEMPOTENCE", "true");

    private static final Properties APP = load();

    private ApplicationContextRunner runner(Map<String, Object> environmentVariables) {
        return new ApplicationContextRunner()
                .withConfiguration(AutoConfigurations.of(KafkaAutoConfiguration.class))
                .withInitializer(context -> context.getEnvironment().getPropertySources().addFirst(
                        new SystemEnvironmentPropertySource("test-systemEnvironment", environmentVariables)))
                .withPropertyValues(appProducerProperties())
                // unresolvable host + no topic auto-creation: guarantees no connection to any broker
                .withPropertyValues("spring.kafka.bootstrap-servers=unit-test-no-connect.invalid:9092",
                        "spring.kafka.admin.auto-create=false");
    }

    @Test
    void standaloneConfigurationIsUnchangedAndAlreadyIdempotentByClientDefault() {
        runner(Map.of()).run(context -> {
            Map<String, Object> configs = producerConfigs(context.getBean(KafkaTemplate.class));
            assertThat(configs).doesNotContainKeys(ProducerConfig.ACKS_CONFIG, ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                    ProducerConfig.RETRIES_CONFIG, ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION);
            assertExistingTimeouts(configs);
            assertReliable(new ProducerConfig(configs));
        });
    }

    @Test
    void haEnvironmentPinsAcksAllAndIdempotenceOnTheTemplatesProducerFactory() {
        runner(HA_ENV).run(context -> {
            Map<String, Object> configs = producerConfigs(context.getBean(KafkaTemplate.class));
            assertThat(configs).containsEntry(ProducerConfig.ACKS_CONFIG, "all")
                    .containsEntry(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
            assertExistingTimeouts(configs);
            assertReliable(new ProducerConfig(configs));
        });
    }

    @Test
    void haRejectsASettingThatWouldDisableIdempotence() {
        runner(HA_ENV).withPropertyValues("spring.kafka.producer.retries=0").run(context -> {
            Map<String, Object> configs = producerConfigs(context.getBean(KafkaTemplate.class));
            assertThatThrownBy(() -> new ProducerConfig(configs)).isInstanceOf(ConfigException.class);
        });
    }

    /** The gateway's existing fire-and-forget timeouts stay exactly as they were. */
    private static void assertExistingTimeouts(Map<String, Object> configs) {
        assertThat(configs).containsEntry(ProducerConfig.MAX_BLOCK_MS_CONFIG, "1000")
                .containsEntry(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG, "5000")
                .containsEntry(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG, "3000");
    }

    private static void assertReliable(ProducerConfig effective) {
        assertThat(effective.getString(ProducerConfig.ACKS_CONFIG)).isIn("all", "-1");
        assertThat(effective.getBoolean(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).isTrue();
        assertThat(effective.getInt(ProducerConfig.RETRIES_CONFIG)).isPositive();
        assertThat(effective.getInt(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION)).isBetween(1, 5);
        assertThat(effective.getString(ProducerConfig.TRANSACTIONAL_ID_CONFIG)).isNull();
        // KafkaProducer requires delivery.timeout.ms >= linger.ms + request.timeout.ms (checked at producer creation)
        long delivery = ((Number) effective.values().get(ProducerConfig.DELIVERY_TIMEOUT_MS_CONFIG)).longValue();
        long linger = ((Number) effective.values().get(ProducerConfig.LINGER_MS_CONFIG)).longValue();
        long request = ((Number) effective.values().get(ProducerConfig.REQUEST_TIMEOUT_MS_CONFIG)).longValue();
        assertThat(delivery).isGreaterThanOrEqualTo(linger + request);
    }

    private static Map<String, Object> producerConfigs(KafkaTemplate<?, ?> template) {
        assertThat(template.getProducerFactory()).isInstanceOf(DefaultKafkaProducerFactory.class);
        return template.getProducerFactory().getConfigurationProperties();
    }

    private static String[] appProducerProperties() {
        return APP.stringPropertyNames().stream()
                .filter(key -> key.startsWith("spring.kafka.producer."))
                .map(key -> key + "=" + APP.getProperty(key))
                .toArray(String[]::new);
    }

    private static Properties load() {
        try {
            return PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
