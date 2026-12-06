package in.FluxGateShield.Gateway.Service;

import org.junit.jupiter.api.Test;

import java.time.ZoneOffset;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Retry-After of a blocked quota = seconds until that UTC window starts again. */
class QuotaServiceTest {

    @Test
    void minuteWindowResetsAtNextMinute() {
        assertEquals(30, QuotaService.secondsUntilReset(0, utc(2026, 12, 4, 10, 0, 30)));
    }

    @Test
    void dayWindowResetsAtMidnightUtc() {
        assertEquals(60, QuotaService.secondsUntilReset(1, utc(2026, 12, 4, 23, 59, 0)));
    }

    @Test
    void monthWindowResetsOnTheFirst() {
        assertEquals(3600, QuotaService.secondsUntilReset(2, utc(2026, 12, 31, 23, 0, 0)));
    }

    private static ZonedDateTime utc(int y, int mo, int d, int h, int mi, int s) {
        return ZonedDateTime.of(y, mo, d, h, mi, s, 0, ZoneOffset.UTC);
    }
}
