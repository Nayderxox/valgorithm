package dev.valgorithm.ingestion;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class RelativeTimeParser {

    private static final Pattern PATTERN = Pattern.compile(
        "^(\\d+)\\s*(mo|yr|y|w|d|hr|h|min|m|sec|s)\\s+ago$"
    );

    private RelativeTimeParser() {
    }

    public static Instant parse(String raw, Instant anchor, int tieBreakerSeconds) {
        Instant base = anchor;
        if (raw != null && !raw.isBlank()) {
            String normalized = raw.trim().toLowerCase(Locale.ROOT);
            if ("just now".equals(normalized) || "now".equals(normalized)) {
                base = anchor;
            } else {
                Matcher matcher = PATTERN.matcher(normalized);
                if (matcher.matches()) {
                    long value = Long.parseLong(matcher.group(1));
                    String unit = matcher.group(2);
                    Duration delta = switch (unit) {
                        case "s", "sec" -> Duration.ofSeconds(value);
                        case "m", "min" -> Duration.ofMinutes(value);
                        case "h", "hr" -> Duration.ofHours(value);
                        case "d" -> Duration.ofDays(value);
                        case "w" -> Duration.ofDays(value * 7L);
                        case "mo" -> Duration.ofDays(value * 30L);
                        case "y", "yr" -> Duration.ofDays(value * 365L);
                        default -> Duration.ZERO;
                    };
                    base = anchor.minus(delta);
                } else {
                    try {
                        base = Instant.parse(raw.trim());
                    } catch (DateTimeParseException ignored) {
                        base = anchor;
                    }
                }
            }
        }
        return base.minusSeconds(tieBreakerSeconds);
    }
}
