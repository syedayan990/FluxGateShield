package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Document.RequestLog;
import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import in.FluxGateShield.Analytics.Event.TrafficEvent;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.data.mongodb.core.MongoTemplate;
import org.springframework.data.mongodb.core.query.Query;
import org.springframework.data.mongodb.core.query.Update;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** AUD-10: per-minute counters are applied exactly once, also when a retry follows a failed upsert. */
class TrafficIngestionServiceTest {

    private final MongoTemplate mongo = mock(MongoTemplate.class);
    private final TrafficIngestionService service = new TrafficIngestionService(mongo);

    @Test
    void normalEventStoresLogWithFlagFalseAppliesCountersOnceAndSetsFlag() {
        assertThat(service.ingest(event("e1", 6L))).isTrue();

        ArgumentCaptor<RequestLog> stored = ArgumentCaptor.forClass(RequestLog.class);
        verify(mongo).insert(stored.capture());
        assertThat(stored.getValue().getMetricsApplied()).isFalse();
        verify(mongo, times(1)).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
        ArgumentCaptor<Update> flag = ArgumentCaptor.forClass(Update.class);
        verify(mongo).updateFirst(any(Query.class), flag.capture(), eq(RequestLog.class));
        assertThat(flag.getValue().getUpdateObject().toJson()).contains("\"metricsApplied\": true");
    }

    @Test
    void duplicateAfterSuccessIsIgnored() {
        when(mongo.insert(any(RequestLog.class))).thenThrow(new DuplicateKeyException("dup"));
        when(mongo.findById("e2", RequestLog.class)).thenReturn(log(true));

        assertThat(service.ingest(event("e2", 6L))).isFalse();
        verify(mongo, never()).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
    }

    @Test
    void oldDocumentWithoutFlagIsTreatedAsAppliedNoDoubleCounting() {
        when(mongo.insert(any(RequestLog.class))).thenThrow(new DuplicateKeyException("dup"));
        when(mongo.findById("e3", RequestLog.class)).thenReturn(log(null));

        assertThat(service.ingest(event("e3", 6L))).isFalse();
        verify(mongo, never()).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
    }

    @Test
    void retryAfterFailedUpsertAppliesCountersExactlyOnce() {
        // attempt 1: log inserted, counter upsert fails -> exception (Kafka retries the record)
        doThrow(new DataAccessResourceFailureException("mongo down"))
                .when(mongo).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
        assertThatThrownBy(() -> service.ingest(event("e4", 6L))).isInstanceOf(DataAccessResourceFailureException.class);
        verify(mongo, never()).updateFirst(any(Query.class), any(Update.class), eq(RequestLog.class));

        // attempt 2 (retry): log exists with metricsApplied=false -> counters applied once, flag set
        reset(mongo);
        when(mongo.insert(any(RequestLog.class))).thenThrow(new DuplicateKeyException("dup"));
        when(mongo.findById("e4", RequestLog.class)).thenReturn(log(false));
        assertThat(service.ingest(event("e4", 6L))).isTrue();
        verify(mongo, times(1)).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
        verify(mongo, times(1)).updateFirst(any(Query.class), any(Update.class), eq(RequestLog.class));

        // attempt 3 (another redelivery): flag now true -> ignored
        reset(mongo);
        when(mongo.insert(any(RequestLog.class))).thenThrow(new DuplicateKeyException("dup"));
        when(mongo.findById("e4", RequestLog.class)).thenReturn(log(true));
        assertThat(service.ingest(event("e4", 6L))).isFalse();
        verify(mongo, never()).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
    }

    @Test
    void eventWithoutOrganizationHasNoCountersAndIsStoredAsApplied() {
        assertThat(service.ingest(event("e5", null))).isTrue();
        ArgumentCaptor<RequestLog> stored = ArgumentCaptor.forClass(RequestLog.class);
        verify(mongo).insert(stored.capture());
        assertThat(stored.getValue().getMetricsApplied()).isTrue();
        verify(mongo, never()).upsert(any(Query.class), any(Update.class), eq(RouteMetricMinute.class));
    }

    private static TrafficEvent event(String id, Long organizationId) {
        TrafficEvent event = new TrafficEvent();
        event.setEventId(id);
        event.setOrganizationId(organizationId);
        event.setRouteId("r1");
        event.setMethod("GET");
        event.setPath("/x");
        event.setStatusCode(200);
        event.setLatencyMs(5);
        event.setTimestamp(Instant.parse("2026-12-07T01:00:00Z"));
        return event;
    }

    private static RequestLog log(Boolean metricsApplied) {
        RequestLog requestLog = new RequestLog();
        requestLog.setMetricsApplied(metricsApplied);
        return requestLog;
    }
}
