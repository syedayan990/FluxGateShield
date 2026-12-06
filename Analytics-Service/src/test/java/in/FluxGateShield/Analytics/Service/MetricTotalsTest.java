package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Document.RouteMetricMinute;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MetricTotalsTest {

    @Test
    void sumsMinutesAndEstimatesP95() {
        RouteMetricMinute minute = new RouteMetricMinute();
        minute.setTotalRequests(100);
        minute.setServerErrorCount(5);
        minute.setTotalLatencyMs(100 * 40);
        minute.setMaxLatencyMs(900);
        // 90 fast requests (<= 50 ms), 10 slow ones (<= 1000 ms)
        minute.setLatencyBuckets(Map.of("le_50", 90L, "le_1000", 10L));

        MetricTotals totals = new MetricTotals();
        totals.add(minute);

        assertEquals(100, totals.getTotalRequests());
        assertEquals(40, totals.avgLatencyMs());
        assertEquals(5.0, totals.errorRatePercent());
        assertEquals(900, totals.p95LatencyMs());   // 95th request is in the le_1000 bucket, capped by max
    }

    @Test
    void bucketsAreChosenByUpperBound() {
        assertEquals("le_10", RouteMetricMinute.bucketFor(3));
        assertEquals("le_100", RouteMetricMinute.bucketFor(100));
        assertEquals("le_inf", RouteMetricMinute.bucketFor(60_000));
    }
}
