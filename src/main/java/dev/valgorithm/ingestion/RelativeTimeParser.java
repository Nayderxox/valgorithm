package dev.valgorithm.ingestion;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RelativeTimeParser {

    private static final Pattern PATTERN = Pattern.compile("^(\\d+)\\s*(mo|m|h|d|w)\\s+ago$");

    private RelativeTimeParser() {
    }

    public static Instant parse(String raw, Instant anchor, int tieBreakerSeconds) {
        Instant base = anchor;
        if (raw != null && !raw.isBlank()) {
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            Matcher matcher = PATTERN.matcher(normalized);
            if (matcher.matches()) {
                long value = Long.parseLong(matcher.group(1));
                String unit = matcher.group(2);
                Duration delta = switch (unit) {
                    case "m" -> Duration.ofMinutes(value);
                    case "h" -> Duration.ofHours(value);
                    case "d" -> Duration.ofDays(value);
                    case "w" -> Duration.ofDays(value * 7L);
                    case "mo" -> Duration.ofDays(value * 30L);
                    default -> Duration.ZERO;
                };
                base = anchor.minus(delta);
            }
        }
        return base.minusSeconds(tieBreakerSeconds);
    }
}
