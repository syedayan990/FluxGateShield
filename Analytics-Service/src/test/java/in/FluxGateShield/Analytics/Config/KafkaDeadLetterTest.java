package in.FluxGateShield.Analytics.Config;

import in.FluxGateShield.Analytics.Event.InvalidTrafficEventException;
import org.apache.kafka.clients.consumer.Consumer;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.clients.producer.RecordMetadata;
import org.apache.kafka.common.KafkaException;
import org.apache.kafka.common.PartitionInfo;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.backoff.FixedBackOff;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.stream.IntStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Drives the REAL DefaultErrorHandler + DeadLetterPublishingRecoverer of KafkaConfig the same way the listener
 * container does after a failed delivery (handleRemaining). Consumer, container and KafkaOperations are mocks:
 * nothing connects to Kafka. The production back-off (3000 ms) is replaced by 0 ms where the retry COUNT is
 * exercised, so the tests do not sleep; the production values are checked separately.
 */
class KafkaDeadLetterTest {

    private static final String TOPIC = "gateway-traffic-events";
    private static final String DLT = TOPIC + ".DLT";
    private static final String GROUP = "analytics-service";

    private KafkaOperations<Object, Object> template;
    private Consumer<Object, Object> consumer;
    private MessageListenerContainer container;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        template = mock(KafkaOperations.class);
        consumer = mock(Consumer.class);
        container = mock(MessageListenerContainer.class);
        when(container.getContainerProperties()).thenReturn(new ContainerProperties(TOPIC));
        when(container.isRunning()).thenReturn(true);
        // the DLT has 3 partitions, like the source topic
        when(consumer.partitionsFor(anyString(), any(Duration.class))).thenReturn(partitions(DLT, 3));
        dltSendSucceeds();
    }

    // ------------------------------------------------------------------ retry policy

    @Test
    void productionRetryPolicyIsUnchanged3000msAnd5Retries() {
        DefaultErrorHandler handler = (DefaultErrorHandler) new KafkaConfig(1, null).kafkaErrorHandler(template);
        FixedBackOff backOff = (FixedBackOff) ReflectionTestUtils.getField(
                ReflectionTestUtils.getField(handler, "failureTracker"), "backOff");
        assertThat(backOff.getInterval()).isEqualTo(3000L);
        assertThat(backOff.getMaxAttempts()).isEqualTo(5L);
        assertThat(handler.isAckAfterHandle()).as("offset committed only after a successful recovery").isTrue();
    }

    @Test
    void transientFailureIsRetried5TimesThenTheOriginalRecordGoesToTheDlt() {
        DefaultErrorHandler handler = handlerWithoutDelay();
        ConsumerRecord<Object, Object> record = record(2, 42L, "17", "{\"eventId\":\"e-1\"}");
        Exception mongoDown = failure(new DataAccessResourceFailureException("MongoDB is down"));

        for (int attempt = 1; attempt <= 5; attempt++) {
            assertStillInRetry(() -> handler.handleRemaining(mongoDown, List.of(record), consumer, container));
        }
        verify(template, never()).send(any(ProducerRecord.class));
        verify(consumer, times(5)).seek(new TopicPartition(TOPIC, 2), 42L);   // redelivered, not skipped

        // 6th failed delivery = retries exhausted -> DLT, record recovered (no exception -> offset may be committed)
        assertThatCode(() -> handler.handleRemaining(mongoDown, List.of(record), consumer, container))
                .doesNotThrowAnyException();
        ProducerRecord<Object, Object> dlt = sentDltRecord();
        assertThat(dlt.topic()).isEqualTo(DLT);
        assertThat(dlt.partition()).isEqualTo(2);
        assertThat(dlt.key()).isEqualTo("17");
        assertThat(dlt.value()).isEqualTo("{\"eventId\":\"e-1\"}");
        assertThat(header(dlt, "x-trace-id")).isEqualTo("trace-abc");                  // original header kept
        assertThat(header(dlt, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(TOPIC);
        assertThat(intHeader(dlt, KafkaHeaders.DLT_ORIGINAL_PARTITION)).isEqualTo(2);
        assertThat(longHeader(dlt, KafkaHeaders.DLT_ORIGINAL_OFFSET)).isEqualTo(42L);
        assertThat(header(dlt, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP);
        assertThat(exceptionHeaders(dlt)).contains(DataAccessResourceFailureException.class.getName());
        assertThat(header(dlt, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("MongoDB is down");
    }

    // ------------------------------------------------------------------ poison messages (production handler)

    @Test
    void invalidJsonGoesToTheDltImmediatelyWithoutRetries() {
        DefaultErrorHandler handler = productionHandler();
        ConsumerRecord<Object, Object> record = record(0, 7L, "5", "{not json");

        assertThatCode(() -> handler.handleRemaining(
                failure(new InvalidTrafficEventException("Unreadable traffic event", new RuntimeException("parse"))),
                List.of(record), consumer, container)).doesNotThrowAnyException();

        ProducerRecord<Object, Object> dlt = sentDltRecord();
        assertThat(dlt.topic()).isEqualTo(DLT);
        assertThat(dlt.partition()).isEqualTo(0);
        assertThat(dlt.key()).isEqualTo("5");
        assertThat(dlt.value()).isEqualTo("{not json");                                  // payload unchanged
        assertThat(exceptionHeaders(dlt)).contains(InvalidTrafficEventException.class.getName());
        verify(consumer, never()).seek(any(TopicPartition.class), any(Long.class));      // no retry
    }

    @Test
    void eventWithoutEventIdGoesToTheDltImmediately() {
        DefaultErrorHandler handler = productionHandler();
        ConsumerRecord<Object, Object> record = record(1, 8L, "5", "{\"path\":\"/x\"}");

        assertThatCode(() -> handler.handleRemaining(
                failure(new InvalidTrafficEventException("Traffic event without eventId")),
                List.of(record), consumer, container)).doesNotThrowAnyException();

        ProducerRecord<Object, Object> dlt = sentDltRecord();
        assertThat(dlt.partition()).isEqualTo(1);
        assertThat(dlt.value()).isEqualTo("{\"path\":\"/x\"}");
        assertThat(header(dlt, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("without eventId");
    }

    // ------------------------------------------------------------------ DLT publication failure

    @Test
    void failedDltPublicationIsNotARecoveryTheRecordIsSeekedBackAndRetried() {
        DefaultErrorHandler handler = productionHandler();
        ConsumerRecord<Object, Object> record = record(2, 99L, "17", "{not json");
        Exception poison = failure(new InvalidTrafficEventException("Unreadable traffic event"));

        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("NOT_ENOUGH_REPLICAS")));
        assertStillInRetry(() -> handler.handleRemaining(poison, List.of(record), consumer, container));
        verify(consumer).seek(new TopicPartition(TOPIC, 2), 99L);   // not committed, will be delivered again

        // next delivery: the DLT is reachable again -> now it is recovered
        dltSendSucceeds();
        assertThatCode(() -> handler.handleRemaining(poison, List.of(record), consumer, container))
                .doesNotThrowAnyException();
        verify(template, times(2)).send(any(ProducerRecord.class));
    }

    @Test
    void afterAFailedDltPublicationTheFullRetryCycleStartsAgain() {
        DefaultErrorHandler handler = handlerWithoutDelay();
        ConsumerRecord<Object, Object> record = record(0, 1L, "1", "{\"eventId\":\"e-2\"}");
        Exception mongoDown = failure(new DataAccessResourceFailureException("MongoDB is down"));
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("broker unavailable")));

        for (int attempt = 1; attempt <= 6; attempt++) {   // 5 retries + failed DLT attempt
            assertStillInRetry(() -> handler.handleRemaining(mongoDown, List.of(record), consumer, container));
        }
        verify(template, times(1)).send(any(ProducerRecord.class));
        for (int attempt = 1; attempt <= 5; attempt++) {   // state was reset: 5 retries again before next DLT try
            assertStillInRetry(() -> handler.handleRemaining(mongoDown, List.of(record), consumer, container));
        }
        verify(template, times(1)).send(any(ProducerRecord.class));
    }

    // ------------------------------------------------------------------ partition mapping

    @Test
    void sourcePartitionMapsToTheSameDltPartition() {
        DefaultErrorHandler handler = productionHandler();
        for (int partition = 0; partition < 3; partition++) {
            handler.handleRemaining(failure(new InvalidTrafficEventException("bad")),
                    List.of(record(partition, 10L + partition, "k", "{bad")), consumer, container);
        }
        ArgumentCaptor<ProducerRecord<Object, Object>> sent = captor();
        verify(template, times(3)).send(sent.capture());
        assertThat(sent.getAllValues()).extracting(ProducerRecord::partition).containsExactly(0, 1, 2);
    }

    @Test
    void nonExistentDltPartitionIsNotUsedTheProducerChoosesInstead() {
        when(consumer.partitionsFor(anyString(), any(Duration.class))).thenReturn(partitions(DLT, 1));
        productionHandler().handleRemaining(failure(new InvalidTrafficEventException("bad")),
                List.of(record(2, 5L, "k", "{bad")), consumer, container);
        assertThat(sentDltRecord().partition()).isNull();
    }

    // ------------------------------------------------------------------ helpers

    private DefaultErrorHandler productionHandler() {
        return (DefaultErrorHandler) new KafkaConfig(1, null).kafkaErrorHandler(template);
    }

    /** Same recoverer and classification as production, same retry COUNT, but no 3 s sleep in tests. */
    private DefaultErrorHandler handlerWithoutDelay() {
        return KafkaConfig.deadLetterErrorHandler(template, new FixedBackOff(0L, KafkaConfig.MAX_RETRIES));
    }

    private static Exception failure(Exception cause) {
        return new ListenerExecutionFailedException("Listener method threw", GROUP, cause);
    }

    private static ConsumerRecord<Object, Object> record(int partition, long offset, String key, String value) {
        ConsumerRecord<Object, Object> record = new ConsumerRecord<>(TOPIC, partition, offset, key, value);
        record.headers().add("x-trace-id", "trace-abc".getBytes(StandardCharsets.UTF_8));
        return record;
    }

    private static void assertStillInRetry(Runnable delivery) {
        assertThatThrownBy(delivery::run)
                .satisfies(e -> assertThat(e.getClass().getSimpleName()).isEqualTo("RecordInRetryException"));
    }

    @SuppressWarnings("unchecked")
    private void dltSendSucceeds() {
        when(template.send(any(ProducerRecord.class))).thenAnswer(invocation -> {
            ProducerRecord<Object, Object> out = invocation.getArgument(0);
            int partition = out.partition() == null ? 0 : out.partition();
            return CompletableFuture.completedFuture(new SendResult<>(out,
                    new RecordMetadata(new TopicPartition(out.topic(), partition), 0L, 0, 0L, 0, 0)));
        });
    }

    private ProducerRecord<Object, Object> sentDltRecord() {
        ArgumentCaptor<ProducerRecord<Object, Object>> sent = captor();
        verify(template).send(sent.capture());
        return sent.getValue();
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<ProducerRecord<Object, Object>> captor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(ProducerRecord.class);
    }

    private static List<PartitionInfo> partitions(String topic, int count) {
        return IntStream.range(0, count).mapToObj(p -> new PartitionInfo(topic, p, null, null, null)).toList();
    }

    private static String header(ProducerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }

    private static int intHeader(ProducerRecord<?, ?> record, String name) {
        return ByteBuffer.wrap(record.headers().lastHeader(name).value()).getInt();
    }

    private static long longHeader(ProducerRecord<?, ?> record, String name) {
        return ByteBuffer.wrap(record.headers().lastHeader(name).value()).getLong();
    }

    private static String exceptionHeaders(ProducerRecord<?, ?> record) {
        return header(record, KafkaHeaders.DLT_EXCEPTION_FQCN) + " " + header(record, KafkaHeaders.DLT_EXCEPTION_CAUSE_FQCN);
    }
}
