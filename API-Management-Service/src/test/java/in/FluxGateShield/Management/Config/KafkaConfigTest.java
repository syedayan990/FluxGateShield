package in.FluxGateShield.Management.Config;

import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Topic replication binding. Uses the REAL property lines from application.properties (not .env, no Kafka):
 * environment variables are simulated as properties with the same name.
 */
class KafkaConfigTest {

    private static final Properties APP = load();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(KafkaConfig.class)
            .withPropertyValues(
                    fromAppProperties("gateway.kafka.configuration-topic"),
                    fromAppProperties("fluxgateshield.kafka.topic.replication-factor"),
                    fromAppProperties("fluxgateshield.kafka.topic.min-insync-replicas"));

    @Test
    void standaloneDefaultsKeepRf1AndBrokerDefaultMinIsr() {
        runner.run(context -> {
            NewTopic topic = context.getBean("gatewayConfigurationTopic", NewTopic.class);
            assertThat(topic.name()).isEqualTo("gateway-configuration-events");
            assertThat(topic.numPartitions()).isEqualTo(1);
            assertThat(topic.replicationFactor()).isEqualTo((short) 1);
            assertThat(topic.configs()).isNullOrEmpty();
        });
    }

    @Test
    void haEnvironmentGivesRf3AndMinIsr2() {
        runner.withPropertyValues("FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR=3",
                        "FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS=2")
                .run(context -> {
                    NewTopic topic = context.getBean("gatewayConfigurationTopic", NewTopic.class);
                    assertThat(topic.numPartitions()).isEqualTo(1);
                    assertThat(topic.replicationFactor()).isEqualTo((short) 3);
                    assertThat(topic.configs()).isEqualTo(Map.of("min.insync.replicas", "2"));
                });
    }

    @Test
    void minIsrAboveReplicationFactorFailsStartup() {
        runner.withPropertyValues("FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR=1",
                        "FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS=2")
                .run(context -> assertThat(context).hasFailed()
                        .getFailure().rootCause().isInstanceOf(IllegalStateException.class)
                        .hasMessageContaining("min-insync-replicas (2)"));
    }

    @Test
    void invalidValuesFailStartup() {
        runner.withPropertyValues("FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR=0")
                .run(context -> assertThat(context).hasFailed());
        runner.withPropertyValues("FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR=3",
                        "FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS=0")
                .run(context -> assertThat(context).hasFailed());
    }

    private static String fromAppProperties(String key) {
        String value = APP.getProperty(key);
        assertThat(value).as("%s in application.properties", key).isNotNull();
        return key + "=" + value;
    }

    private static Properties load() {
        try {
            return PropertiesLoaderUtils.loadProperties(new ClassPathResource("application.properties"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
