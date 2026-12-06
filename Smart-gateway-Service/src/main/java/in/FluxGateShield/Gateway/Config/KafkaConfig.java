package in.FluxGateShield.Gateway.Config;

import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.config.TopicConfig;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.SeekUtils;
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Kafka topics used by the gateway. Spring creates them at startup if they don't exist
 * (an existing topic's replication factor / configs are never changed).
 * <pre>
 *   gateway-configuration-events     : Management  -> Gateway    ("routes changed, reload")
 *   gateway-configuration-events.DLT : records the gateway could not process (see KAFKA_CONSUMER_RETRY_DLT.md)
 *   gateway-traffic-events           : Gateway     -> Analytics  (one event per request)
 * </pre>
 * Replication: standalone = RF 1 and no topic-level min.insync.replicas (broker default);
 * Kafka HA (compose.kafka-ha-apps.yaml) = RF 3 and min.insync.replicas 2. See KAFKA_TOPIC_REPLICATION.md.
 */
@Configuration
public class KafkaConfig {

    /** Suffix of the dead letter topics (spring-kafka's own default would be "-dlt"). */
    public static final String DLT_SUFFIX = ".DLT";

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
    public NewTopic gatewayConfigurationTopic(@Value("${gateway.kafka.configuration-topic}") String topic) {
        return topic(topic, 1);
    }

    /** Dead letter topic: same partition count as the source (1), so partition 0 -> partition 0. */
    @Bean
    public NewTopic gatewayConfigurationDltTopic(@Value("${gateway.kafka.configuration-topic}") String topic) {
        return topic(topic + DLT_SUFFIX, 1);
    }

    @Bean
    public NewTopic gatewayTrafficTopic(@Value("${gateway.kafka.traffic-topic}") String topic) {
        // 3 partitions: Analytics can later run 3 consumers in parallel
        return topic(topic, 3);
    }

    /**
     * Error handling for the configuration listener. The retry policy is UNCHANGED: before this bean existed the
     * container used spring-kafka's default (10 attempts, no delay = {@link SeekUtils#DEFAULT_BACK_OFF}), which
     * logged and skipped the record afterwards. Now, after the same retries, the record goes to
     * gateway-configuration-events.DLT instead of being skipped.
     * <p>
     * The listener itself practically never fails: the event is only a "something changed" signal and
     * GatewayConfigurationLoader.refresh() handles Management outages itself (keep last good config,
     * 60 s scheduled refresh). The DLT is the safety net for unexpected exceptions.
     */
    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafkaOperations) {
        return deadLetterErrorHandler(kafkaOperations, new FixedBackOff(0L, SeekUtils.DEFAULT_MAX_FAILURES - 1));
    }

    static DefaultErrorHandler deadLetterErrorHandler(KafkaOperations<?, ?> kafkaOperations, BackOff backOff) {
        // <source topic>.DLT, same partition as the source record (the DLT has the same partition count;
        // the recoverer falls back to producer-chosen partitioning if that partition does not exist)
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaOperations,
                (record, exception) -> new TopicPartition(record.topic() + DLT_SUFFIX, record.partition()));
        // a failed / timed-out DLT send throws -> the record is NOT treated as recovered, it is not committed
        // and is retried again (this is the spring-kafka default; set explicitly because we rely on it)
        recoverer.setFailIfSendResultIsError(true);
        return new DefaultErrorHandler(recoverer, backOff);
    }

    private NewTopic topic(String name, int partitions) {
        TopicBuilder builder = TopicBuilder.name(name).partitions(partitions).replicas(replicationFactor);
        if (minInSyncReplicas != null) {
            builder.config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(minInSyncReplicas));
        }
        return builder.build();
    }
}
