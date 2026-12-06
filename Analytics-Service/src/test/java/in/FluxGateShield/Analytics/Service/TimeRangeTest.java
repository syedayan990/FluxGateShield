package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Exception.ApiException;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TimeRangeTest {

    @Test
    void parsesCommonRanges() {
        assertEquals(60, TimeRange.lastPeriod("1h").minutes());
        assertEquals(7 * 24 * 60, TimeRange.lastPeriod("7d").minutes());
        assertEquals(24 * 60, TimeRange.lastPeriod(null).minutes());   // default
    }

    @Test
    void choosesChartResolution() {
        assertEquals(1, TimeRange.lastPeriod("1h").suggestedBucketMinutes());
        assertEquals(15, TimeRange.lastPeriod("24h").suggestedBucketMinutes());
    }

    @Test
    void rejectsBadInput() {
        assertThrows(ApiException.class, () -> TimeRange.lastPeriod("abc"));
        assertThrows(ApiException.class, () -> TimeRange.lastPeriod("90d"));
    }
}
