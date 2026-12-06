package in.FluxGateShield.Analytics.Config;

import in.FluxGateShield.Analytics.Event.InvalidTrafficEventException;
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
import org.springframework.util.backoff.BackOff;
import org.springframework.util.backoff.FixedBackOff;

/**
 * Replication of the declared topics: standalone = RF 1 and no topic-level min.insync.replicas (broker default);
 * Kafka HA (compose.kafka-ha-apps.yaml) = RF 3 and min.insync.replicas 2. See KAFKA_TOPIC_REPLICATION.md.
 * An existing topic's replication factor / configs are never changed.
 * <p>
 * Retry + dead letter topic: see KAFKA_CONSUMER_RETRY_DLT.md.
 */
@Configuration
public class KafkaConfig {

    /** Suffix of the dead letter topics (spring-kafka's own default would be "-dlt"). */
    public static final String DLT_SUFFIX = ".DLT";
    /** Existing retry policy for transient failures (e.g. MongoDB restarting): 5 retries, 3 s apart. */
    static final long RETRY_INTERVAL_MS = 3000L;
    static final long MAX_RETRIES = 5L;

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

    /** Same definition as in the gateway, so it does not matter which service starts first. */
    @Bean
    public NewTopic gatewayTrafficTopic(@Value("${analytics.kafka.traffic-topic}") String topic) {
        return topic(topic, 3);
    }

    /** Dead letter topic: same partition count as the source, so source partition N -> DLT partition N. */
    @Bean
    public NewTopic gatewayTrafficDltTopic(@Value("${analytics.kafka.traffic-topic}") String topic) {
        return topic(topic + DLT_SUFFIX, 3);
    }

    /**
     * Transient failures (e.g. MongoDB restarting): retry 5 times, 3 seconds apart, then publish the record to
     * gateway-traffic-events.DLT. Invalid events ({@link InvalidTrafficEventException}) go to the DLT at once.
     * Spring Boot plugs this bean into all @KafkaListener methods.
     */
    @Bean
    public CommonErrorHandler kafkaErrorHandler(KafkaOperations<?, ?> kafkaOperations) {
        return deadLetterErrorHandler(kafkaOperations, new FixedBackOff(RETRY_INTERVAL_MS, MAX_RETRIES));
    }

    static DefaultErrorHandler deadLetterErrorHandler(KafkaOperations<?, ?> kafkaOperations, BackOff backOff) {
        // <source topic>.DLT, same partition as the source record (the DLT has the same partition count;
        // the recoverer falls back to producer-chosen partitioning if that partition does not exist)
        DeadLetterPublishingRecoverer recoverer = new DeadLetterPublishingRecoverer(kafkaOperations,
                (record, exception) -> new TopicPartition(record.topic() + DLT_SUFFIX, record.partition()));
        // a failed / timed-out DLT send throws -> the record is NOT treated as recovered, it is not committed
        // and is retried again (this is the spring-kafka default; set explicitly because we rely on it)
        recoverer.setFailIfSendResultIsError(true);
        DefaultErrorHandler errorHandler = new DefaultErrorHandler(recoverer, backOff);
        errorHandler.addNotRetryableExceptions(InvalidTrafficEventException.class);
        return errorHandler;
    }

    private NewTopic topic(String name, int partitions) {
        TopicBuilder builder = TopicBuilder.name(name).partitions(partitions).replicas(replicationFactor);
        if (minInSyncReplicas != null) {
            builder.config(TopicConfig.MIN_IN_SYNC_REPLICAS_CONFIG, String.valueOf(minInSyncReplicas));
        }
        return builder.build();
    }
}
