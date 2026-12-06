package in.FluxGateShield.Gateway.Model;

import org.springframework.http.HttpHeaders;

/**
 * Result of the plan quota check. remaining = -1 means "no limit in this window".
 *
 * @param exceededWindow "minute" | "day" | "month" when blocked, otherwise null
 */
public record QuotaResult(boolean allowed,
                          String planName,
                          String exceededWindow,
                          long exceededLimit,
                          long retryAfterSeconds,
                          long limitMinute, long remainingMinute,
                          long limitDay, long remainingDay,
                          long limitMonth, long remainingMonth) {

    public static QuotaResult unlimited(String planName) {
        return new QuotaResult(true, planName, null, 0, 0, -1, -1, -1, -1, -1, -1);
    }

    /** Adds X-Quota-* headers so the client can see how much of its plan is left. */
    public void writeHeaders(HttpHeaders headers) {
        if (planName != null) {
            headers.set("X-Quota-Plan", planName);
        }
        write(headers, "Minute", limitMinute, remainingMinute);
        write(headers, "Day", limitDay, remainingDay);
        write(headers, "Month", limitMonth, remainingMonth);
    }

    private static void write(HttpHeaders headers, String window, long limit, long remaining) {
        if (limit > 0) {
            headers.set("X-Quota-Limit-" + window, String.valueOf(limit));
            headers.set("X-Quota-Remaining-" + window, String.valueOf(Math.max(remaining, 0)));
        }
    }
}
