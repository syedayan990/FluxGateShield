package in.FluxGateShield.Gateway.Config;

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
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.listener.ContainerProperties;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.listener.ListenerExecutionFailedException;
import org.springframework.kafka.listener.MessageListenerContainer;
import org.springframework.kafka.listener.SeekUtils;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.kafka.support.SendResult;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.util.backoff.FixedBackOff;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;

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
 * Drives the REAL DefaultErrorHandler + DeadLetterPublishingRecoverer of the gateway's KafkaConfig the way the
 * listener container does after a failed delivery. Consumer, container and KafkaOperations are mocks:
 * nothing connects to Kafka. The production back-off has no delay, so the production bean is used as is.
 */
class KafkaDeadLetterTest {

    private static final String TOPIC = "gateway-configuration-events";
    private static final String DLT = TOPIC + ".DLT";
    private static final String GROUP = "smart-gateway-configuration-2b1c";

    private KafkaOperations<Object, Object> template;
    private Consumer<Object, Object> consumer;
    private MessageListenerContainer container;
    private DefaultErrorHandler handler;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        template = mock(KafkaOperations.class);
        consumer = mock(Consumer.class);
        container = mock(MessageListenerContainer.class);
        when(container.getContainerProperties()).thenReturn(new ContainerProperties(TOPIC));
        when(container.isRunning()).thenReturn(true);
        when(consumer.partitionsFor(anyString(), any(Duration.class)))
                .thenReturn(List.of(new PartitionInfo(DLT, 0, null, null, null)));   // DLT has 1 partition
        dltSendSucceeds();
        handler = (DefaultErrorHandler) new KafkaConfig(1, null).kafkaErrorHandler(template);
    }

    @Test
    void retryPolicyIsTheUnchangedSpringKafkaDefault() {
        FixedBackOff backOff = (FixedBackOff) ReflectionTestUtils.getField(
                ReflectionTestUtils.getField(handler, "failureTracker"), "backOff");
        assertThat(backOff.getInterval()).isEqualTo(SeekUtils.DEFAULT_BACK_OFF.getInterval()).isZero();
        assertThat(backOff.getMaxAttempts()).isEqualTo(SeekUtils.DEFAULT_BACK_OFF.getMaxAttempts()).isEqualTo(9L);
        assertThat(handler.isAckAfterHandle()).isTrue();
    }

    @Test
    void unexpectedFailureIsRetried9TimesThenTheOriginalRecordGoesToTheDlt() {
        ConsumerRecord<Object, Object> record = record(0, 12L);
        Exception failure = failure(new IllegalStateException("unexpected"));

        for (int attempt = 1; attempt <= 9; attempt++) {
            assertStillInRetry(() -> handler.handleRemaining(failure, List.of(record), consumer, container));
        }
        verify(template, never()).send(any(ProducerRecord.class));
        verify(consumer, times(9)).seek(new TopicPartition(TOPIC, 0), 12L);

        assertThatCode(() -> handler.handleRemaining(failure, List.of(record), consumer, container))
                .doesNotThrowAnyException();
        ArgumentCaptor<ProducerRecord<Object, Object>> sent = captor();
        verify(template).send(sent.capture());
        ProducerRecord<Object, Object> dlt = sent.getValue();
        assertThat(dlt.topic()).isEqualTo(DLT);
        assertThat(dlt.partition()).isEqualTo(0);
        assertThat(dlt.key()).isEqualTo("7:route-1");
        assertThat(dlt.value()).isEqualTo("{\"changeType\":\"ROUTE_UPDATED\"}");
        assertThat(header(dlt, "x-trace-id")).isEqualTo("trace-xyz");
        assertThat(header(dlt, KafkaHeaders.DLT_ORIGINAL_TOPIC)).isEqualTo(TOPIC);
        assertThat(ByteBuffer.wrap(dlt.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_PARTITION).value()).getInt())
                .isZero();
        assertThat(ByteBuffer.wrap(dlt.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_OFFSET).value()).getLong())
                .isEqualTo(12L);
        assertThat(header(dlt, KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP)).isEqualTo(GROUP);
        assertThat(header(dlt, KafkaHeaders.DLT_EXCEPTION_MESSAGE)).contains("unexpected");
    }

    @Test
    void failedDltPublicationIsNotARecovery() {
        ConsumerRecord<Object, Object> record = record(0, 30L);
        Exception failure = failure(new IllegalStateException("unexpected"));
        when(template.send(any(ProducerRecord.class)))
                .thenReturn(CompletableFuture.failedFuture(new KafkaException("NOT_ENOUGH_REPLICAS")));

        for (int attempt = 1; attempt <= 10; attempt++) {   // 9 retries + failed DLT attempt
            assertStillInRetry(() -> handler.handleRemaining(failure, List.of(record), consumer, container));
        }
        verify(template, times(1)).send(any(ProducerRecord.class));
        verify(consumer, times(10)).seek(new TopicPartition(TOPIC, 0), 30L);   // never skipped / committed
    }

    private static Exception failure(Exception cause) {
        return new ListenerExecutionFailedException("Listener method threw", GROUP, cause);
    }

    private static ConsumerRecord<Object, Object> record(int partition, long offset) {
        ConsumerRecord<Object, Object> record = new ConsumerRecord<>(TOPIC, partition, offset, "7:route-1",
                "{\"changeType\":\"ROUTE_UPDATED\"}");
        record.headers().add("x-trace-id", "trace-xyz".getBytes(StandardCharsets.UTF_8));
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
            return CompletableFuture.completedFuture(new SendResult<>(out,
                    new RecordMetadata(new TopicPartition(out.topic(), 0), 0L, 0, 0L, 0, 0)));
        });
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static ArgumentCaptor<ProducerRecord<Object, Object>> captor() {
        return (ArgumentCaptor) ArgumentCaptor.forClass(ProducerRecord.class);
    }

    private static String header(ProducerRecord<?, ?> record, String name) {
        Header header = record.headers().lastHeader(name);
        return header == null ? null : new String(header.value(), StandardCharsets.UTF_8);
    }
}
