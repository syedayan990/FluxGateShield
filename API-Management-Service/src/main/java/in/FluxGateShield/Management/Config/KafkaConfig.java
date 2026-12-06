package in.FluxGateShield.Management.Config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Topics declared by Management. Spring creates them at startup only if they don't exist yet
 * (an existing topic's replication factor / configs are never changed).
 * <p>
 * Replication: standalone = RF 1 and no topic-level min.insync.replicas (broker default);
 * Kafka HA (compose.kafka-ha-apps.yaml) = RF 3 and min.insync.replicas 2. See KAFKA_TOPIC_REPLICATION.md.
 */
@Configuration
public class KafkaConfig {

    private final int replicationFactor;
    /** null = not set on the topic, the broker default applies (unchanged standalone behaviour). */
    private final Integer minInSyncReplicas;

    public KafkaConfig(
            @Value("${fluxgateshield.kafka.topic.replication-factor:1}") int replicationFactor,
            @Value("${fluxgateshield.kafka.topic.min-insync-replicas:}") Integer minInSyncReplicas) {
        if (replicationFactor < 1) {
            throw new IllegalStateException(
                    "fluxgateshield.kafka.topic.replication-factor must be >= 1 but was " + replicationFactor);
        }
        if (minInSyncReplicas != null && (minInSyncReplicas < 1 || minInSyncReplicas > replicationFactor)) {
            throw new IllegalStateException("fluxgateshield.kafka.topic.min-insync-replicas (" + minInSyncReplicas
                    + ") must be between 1 and the replication factor (" + replicationFactor + ")");
        }
        this.replicationFactor = replicationFactor;
        this.minInSyncReplicas = minInSyncReplicas;
    }

    @Bean
    public NewTopic gatewayConfigurationTopic(
            @Value("${gateway.kafka.configuration-topic}") String topic) {
        return topic(topic, 1);
    }

    private NewTopic topic(String name, int partitions) {
        TopicBuilder builder = TopicBuilder.name(name).partitions(partitions).replicas(replicationFactor);
        if (minInSyncReplicas != null) {
            builder.config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(minInSyncReplicas));
        }
        return builder.build();
    }
}
