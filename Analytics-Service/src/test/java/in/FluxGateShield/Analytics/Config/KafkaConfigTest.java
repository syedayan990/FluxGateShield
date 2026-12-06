package in.FluxGateShield.Analytics.Config;

import org.apache.kafka.clients.admin.NewTopic;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Map;
import java.util.Properties;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

/**
 * Topic replication binding. Uses the REAL property lines from application.properties (not .env, no Kafka):
 * environment variables are simulated as properties with the same name.
 */
class KafkaConfigTest {

    private static final Properties APP = load();

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(KafkaConfig.class)
            // the DLT error handler needs a template; a mock never connects to Kafka
            .withBean(KafkaOperations.class, () -> mock(KafkaOperations.class))
            .withPropertyValues(
                    fromAppProperties("analytics.kafka.traffic-topic"),
                    fromAppProperties("fluxgateshield.kafka.topic.replication-factor"),
                    fromAppProperties("fluxgateshield.kafka.topic.min-insync-replicas"));

    @Test
    void standaloneDefaultsKeepRf1AndBrokerDefaultMinIsr() {
        runner.run(context -> {
            NewTopic topic = context.getBean("gatewayTrafficTopic", NewTopic.class);
            assertThat(topic.name()).isEqualTo("gateway-traffic-events");
            assertThat(topic.numPartitions()).isEqualTo(3);
            assertThat(topic.replicationFactor()).isEqualTo((short) 1);
            assertThat(topic.configs()).isNullOrEmpty();

            NewTopic dlt = context.getBean("gatewayTrafficDltTopic", NewTopic.class);
            assertThat(dlt.name()).isEqualTo("gateway-traffic-events.DLT");
            assertThat(dlt.numPartitions()).isEqualTo(3);
            assertThat(dlt.replicationFactor()).isEqualTo((short) 1);
            assertThat(dlt.configs()).isNullOrEmpty();

            assertThat(context).hasSingleBean(CommonErrorHandler.class);
        });
    }

    @Test
    void haEnvironmentGivesRf3AndMinIsr2() {
        runner.withPropertyValues("FLUXGATESHIELD_KAFKA_TOPIC_REPLICATION_FACTOR=3",
                        "FLUXGATESHIELD_KAFKA_MIN_INSYNC_REPLICAS=2")
                .run(context -> {
                    for (String bean : new String[] {"gatewayTrafficTopic", "gatewayTrafficDltTopic"}) {
                        NewTopic topic = context.getBean(bean, NewTopic.class);
                        assertThat(topic.numPartitions()).as(bean).isEqualTo(3);
                        assertThat(topic.replicationFactor()).as(bean).isEqualTo((short) 3);
                        assertThat(topic.configs()).as(bean).isEqualTo(Map.of("min.insync.replicas", "2"));
                    }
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
