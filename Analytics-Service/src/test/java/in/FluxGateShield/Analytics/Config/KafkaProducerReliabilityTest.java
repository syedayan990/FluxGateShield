package in.FluxGateShield.Analytics.Config;

import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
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

/**
 * Analytics became a producer in Step 7 (dead letter publishing). Effective configuration of the auto-configured
 * KafkaTemplate that the DeadLetterPublishingRecoverer uses: real spring.kafka.* lines of application.properties,
 * HA environment variables of compose.kafka-ha-apps.yaml via a real system-environment property source.
 * No producer is created and nothing connects to Kafka.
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
                .withPropertyValues(appKafkaProperties())
                // unresolvable host + no topic auto-creation: guarantees no connection to any broker
                .withPropertyValues("spring.kafka.bootstrap-servers=unit-test-no-connect.invalid:9092",
                        "spring.kafka.admin.auto-create=false");
    }

    @Test
    void standaloneHasNoProducerOverridesStringSerializersAndIsIdempotentByClientDefault() {
        runner(Map.of()).run(context -> {
            Map<String, Object> configs = producerConfigs(context.getBean(KafkaTemplate.class));
            assertThat(configs).doesNotContainKeys(ProducerConfig.ACKS_CONFIG, ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG,
                    ProducerConfig.RETRIES_CONFIG, ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION);
            // DLT records keep the original String key / value bytes
            assertThat(configs).containsEntry(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class)
                    .containsEntry(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
            assertReliable(new ProducerConfig(configs));
        });
    }

    @Test
    void haEnvironmentPinsAcksAllAndIdempotence() {
        runner(HA_ENV).run(context -> {
            Map<String, Object> configs = producerConfigs(context.getBean(KafkaTemplate.class));
            assertThat(configs).containsEntry(ProducerConfig.ACKS_CONFIG, "all")
                    .containsEntry(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG, "true");
            assertReliable(new ProducerConfig(configs));
        });
    }

    private static void assertReliable(ProducerConfig effective) {
        assertThat(effective.getString(ProducerConfig.ACKS_CONFIG)).isIn("all", "-1");
        assertThat(effective.getBoolean(ProducerConfig.ENABLE_IDEMPOTENCE_CONFIG)).isTrue();
        assertThat(effective.getInt(ProducerConfig.RETRIES_CONFIG)).isPositive();
        assertThat(effective.getInt(ProducerConfig.MAX_IN_FLIGHT_REQUESTS_PER_CONNECTION)).isBetween(1, 5);
        assertThat(effective.getString(ProducerConfig.TRANSACTIONAL_ID_CONFIG)).isNull();
    }

    private static Map<String, Object> producerConfigs(KafkaTemplate<?, ?> template) {
        assertThat(template.getProducerFactory()).isInstanceOf(DefaultKafkaProducerFactory.class);
        return template.getProducerFactory().getConfigurationProperties();
    }

    private static String[] appKafkaProperties() {
        return APP.stringPropertyNames().stream()
                .filter(key -> key.startsWith("spring.kafka.") && !key.equals("spring.kafka.bootstrap-servers"))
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
