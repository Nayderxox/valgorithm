package dev.valgorithm.ingestion;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Parses R6 tracker CSV exports with header:
 * when,map,mode,result,score,RP,RP_delta,K,D,A,KD,HS_pct,badges
 *
 * <p>Handles dirty rows gracefully: Rollback entries, blank map/score/K/D/A,
 * signed RP deltas (+47 / -23), and percentage-suffixed HS_pct.
 */
public final class R6TrackerCsvParser implements MatchDataSource {

    private final String csvContent;
    private final Instant anchor;

    public R6TrackerCsvParser(Path csvPath, Instant anchor) throws IOException {
        this(Files.readString(csvPath, StandardCharsets.UTF_8), anchor);
    }

    public R6TrackerCsvParser(String csvContent, Instant anchor) {
        this.csvContent = csvContent;
        this.anchor = anchor;
    }

    @Override
    public List<MatchRecord> load(String playerHandle) {
        List<String> lines = csvContent.lines()
            .filter(line -> !line.isBlank())
            .toList();
        if (lines.size() <= 1) {
            return List.of();
        }
        List<MatchRecord> parsed = new ArrayList<>();
        // Skip header at index 0. Tracker CSVs are newest-first.
        for (int i = 1; i < lines.size(); i++) {
            String[] cols = splitCsvLine(lines.get(i), 13);
            String when = cols[0];
            String mapRaw = blankToNull(cols[1]);
            MatchMode mode = parseMode(cols[2]);
            MatchResult result = MatchResult.fromLabel(cols[3]);
            int[] score = parseScore(cols[4]);
            Integer rpAfter = parseNullableInt(cols[5]);
            Integer rpDelta = parseSignedInt(cols[6]);
            Integer kills = parseNullableInt(cols[7]);
            Integer deaths = parseNullableInt(cols[8]);
            Integer assists = parseNullableInt(cols[9]);
            Double kd = parseNullableDouble(cols[10]);
            Double hsPct = parsePercent(cols[11]);
            String badges = blankToNull(cols[12]);

            boolean dirty = result == MatchResult.ROLLBACK
                || mapRaw == null
                || score == null
                || kills == null
                || deaths == null;
            boolean overtime = score != null && (score[0] + score[1]) >= 8;

            Instant playedAt = RelativeTimeParser.parse(when, anchor, i * 60);
            String matchId = "r6-" + playerHandle.toLowerCase(Locale.ROOT) + "-" + (lines.size() - i);
            PlayerStatsRecord stats = new PlayerStatsRecord(
                playerHandle,
                result,
                null,
                null,
                rpAfter,
                rpDelta,
                kills,
                deaths,
                assists,
                kd,
                null,
                null,
                hsPct,
                null,
                badges,
                dirty
            );
            parsed.add(new MatchRecord(
                matchId,
                GameTitle.R6_SIEGE,
                mode,
                mapRaw,
                playedAt,
                score == null ? null : score[0],
                score == null ? null : score[1],
                overtime,
                "csv_r6_tracker",
                null,
                stats,
                List.of()
            ));
        }
        // Return strictly chronological order (oldest first).
        Collections.reverse(parsed);
        return parsed;
    }

    static String[] splitCsvLine(String line, int expectedColumns) {
        String[] raw = line.split(",", -1);
        String[] out = new String[expectedColumns];
        for (int i = 0; i < expectedColumns; i++) {
            out[i] = i < raw.length ? raw[i].trim() : "";
        }
        return out;
    }

    static String blankToNull(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.trim();
    }

    static Integer parseNullableInt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Integer.parseInt(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static Integer parseSignedInt(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = value.trim();
        if (cleaned.startsWith("+")) {
            cleaned = cleaned.substring(1);
        }
        return parseNullableInt(cleaned);
    }

    static Double parseNullableDouble(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException ex) {
            return null;
        }
    }

    static Double parsePercent(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String cleaned = value.trim().replace("%", "");
        return parseNullableDouble(cleaned);
    }

    static int[] parseScore(String value) {
        if (value == null || value.isBlank() || !value.contains(":")) {
            return null;
        }
        String[] parts = value.trim().split(":");
        if (parts.length != 2) {
            return null;
        }
        Integer left = parseNullableInt(parts[0]);
        Integer right = parseNullableInt(parts[1]);
        if (left == null || right == null) {
            return null;
        }
        return new int[] {left, right};
    }

    private static MatchMode parseMode(String raw) {
        if (raw == null || raw.isBlank()) {
            return MatchMode.OTHER;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT);
        if (norm.contains("unranked")) {
            return MatchMode.UNRANKED;
        }
        if (norm.contains("ranked")) {
            return MatchMode.RANKED;
        }
        if (norm.contains("quick")) {
            return MatchMode.QUICK_MATCH;
        }
        return MatchMode.OTHER;
    }
}
