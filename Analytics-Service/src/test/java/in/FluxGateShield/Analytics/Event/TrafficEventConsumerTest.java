package in.FluxGateShield.Analytics.Event;

import in.FluxGateShield.Analytics.Service.TrafficIngestionService;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The listener method itself (no Kafka, no MongoDB: the ingestion service is a mock). */
class TrafficEventConsumerTest {

    private final TrafficIngestionService ingestionService = mock(TrafficIngestionService.class);
    private final TrafficEventConsumer consumer = new TrafficEventConsumer(ingestionService, JsonMapper.builder().build());

    @Test
    void validEventIsIngested() {
        consumer.onTrafficEvent("{\"eventId\":\"e-1\",\"organizationId\":7,\"path\":\"/orders\",\"statusCode\":200}");
        ArgumentCaptor<TrafficEvent> event = ArgumentCaptor.forClass(TrafficEvent.class);
        verify(ingestionService).ingest(event.capture());
        assertThat(event.getValue().getEventId()).isEqualTo("e-1");
    }

    @Test
    void invalidJsonIsNotSilentlySkippedButThrowsANonRetryableException() {
        assertThatThrownBy(() -> consumer.onTrafficEvent("{not json"))
                .isInstanceOf(InvalidTrafficEventException.class)
                .hasCauseInstanceOf(JacksonException.class);
        verify(ingestionService, never()).ingest(any());
    }

    @Test
    void missingOrBlankEventIdThrowsANonRetryableException() {
        assertThatThrownBy(() -> consumer.onTrafficEvent("{\"path\":\"/orders\"}"))
                .isInstanceOf(InvalidTrafficEventException.class)
                .hasMessageContaining("without eventId");
        assertThatThrownBy(() -> consumer.onTrafficEvent("{\"eventId\":\"  \"}"))
                .isInstanceOf(InvalidTrafficEventException.class);
        verify(ingestionService, never()).ingest(any());
    }

    @Test
    void mongoFailureIsPropagatedSoTheErrorHandlerRetriesIt() {
        when(ingestionService.ingest(any())).thenThrow(new DataAccessResourceFailureException("MongoDB is down"));
        assertThatThrownBy(() -> consumer.onTrafficEvent("{\"eventId\":\"e-2\"}"))
                .isInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void duplicateEventIsStillJustIgnored() {
        when(ingestionService.ingest(any())).thenReturn(false);
        consumer.onTrafficEvent("{\"eventId\":\"e-3\"}");
        verify(ingestionService).ingest(any());
    }
}
