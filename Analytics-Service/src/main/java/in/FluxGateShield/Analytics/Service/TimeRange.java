package in.FluxGateShield.Analytics.Service;

import in.FluxGateShield.Analytics.Exception.ApiException;
import org.springframework.http.HttpStatus;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A time window like "last 24 hours", parsed from strings such as 15m, 1h, 24h, 7d.
 * <p>
 * "to" is rounded UP to the next full minute so the current minute is included.
 */
public record TimeRange(Instant from, Instant to) {

    private static final Pattern FORMAT = Pattern.compile("^(\\d{1,4})([mhd])$");
    private static final Duration MAX = Duration.ofDays(30);

    public static TimeRange lastPeriod(String range) {
        String value = range == null || range.isBlank() ? "24h" : range.trim().toLowerCase();
        Matcher matcher = FORMAT.matcher(value);
        if (!matcher.matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "range must look like 15m, 1h, 24h or 7d");
        }

        long amount = Long.parseLong(matcher.group(1));
        Duration duration = switch (matcher.group(2)) {
            case "m" -> Duration.ofMinutes(amount);
            case "h" -> Duration.ofHours(amount);
            default -> Duration.ofDays(amount);
        };
        if (duration.isZero() || duration.compareTo(MAX) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "range must be between 1m and 30d");
        }

        Instant to = Instant.now().truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES);
        return new TimeRange(to.minus(duration), to);
    }

    public long minutes() {
        return Duration.between(from, to).toMinutes();
    }

    /** Picks a chart resolution so a chart never has thousands of points. */
    public int suggestedBucketMinutes() {
        long minutes = minutes();
        if (minutes <= 60) return 1;
        if (minutes <= 6 * 60) return 5;
        if (minutes <= 24 * 60) return 15;
        if (minutes <= 7 * 24 * 60) return 60;
        return 360;
    }
}
