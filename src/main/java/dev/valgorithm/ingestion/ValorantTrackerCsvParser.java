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
 * Parses Valorant tracker CSV exports with header:
 * when,map,placement,agent,result,score,K,D,A,KD,DD_delta,ACS,HS_pct,TRS,badges
 *
 * <p>Handles both Swiftplay (5:x) and Competitive (13:x / OT) scores.
 */
public final class ValorantTrackerCsvParser implements MatchDataSource {

    private final String csvContent;
    private final Instant anchor;

    public ValorantTrackerCsvParser(Path csvPath, Instant anchor) throws IOException {
        this(Files.readString(csvPath, StandardCharsets.UTF_8), anchor);
    }

    public ValorantTrackerCsvParser(String csvContent, Instant anchor) {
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
        for (int i = 1; i < lines.size(); i++) {
            String[] cols = R6TrackerCsvParser.splitCsvLine(lines.get(i), 15);
            String when = cols[0];
            String mapRaw = R6TrackerCsvParser.blankToNull(cols[1]);
            String placement = R6TrackerCsvParser.blankToNull(cols[2]);
            String agent = R6TrackerCsvParser.blankToNull(cols[3]);
            MatchResult result = MatchResult.fromLabel(cols[4]);
            int[] score = R6TrackerCsvParser.parseScore(cols[5]);
            Integer kills = R6TrackerCsvParser.parseNullableInt(cols[6]);
            Integer deaths = R6TrackerCsvParser.parseNullableInt(cols[7]);
            Integer assists = R6TrackerCsvParser.parseNullableInt(cols[8]);
            Double kd = R6TrackerCsvParser.parseNullableDouble(cols[9]);
            Integer ddDelta = R6TrackerCsvParser.parseSignedInt(cols[10]);
            Integer acs = R6TrackerCsvParser.parseNullableInt(cols[11]);
            Double hsPct = R6TrackerCsvParser.parsePercent(cols[12]);
            Double trs = R6TrackerCsvParser.parseNullableDouble(cols[13]);
            String badges = R6TrackerCsvParser.blankToNull(cols[14]);

            boolean dirty = mapRaw == null || score == null || kills == null || deaths == null;
            MatchMode mode = inferMode(score);
            boolean overtime = score != null && isOvertime(mode, score[0], score[1]);

            Instant playedAt = RelativeTimeParser.parse(when, anchor, i * 60);
            String matchId = "val-" + playerHandle.toLowerCase(Locale.ROOT) + "-" + (lines.size() - i);
            PlayerStatsRecord stats = new PlayerStatsRecord(
                playerHandle,
                result,
                agent,
                placement,
                null,
                null,
                kills,
                deaths,
                assists,
                kd,
                ddDelta,
                acs,
                hsPct,
                trs,
                badges,
                dirty
            );
            parsed.add(new MatchRecord(
                matchId,
                GameTitle.VALORANT,
                mode,
                mapRaw,
                playedAt,
                score == null ? null : score[0],
                score == null ? null : score[1],
                overtime,
                "csv_valorant_tracker",
                null,
                stats,
                List.of()
            ));
        }
        Collections.reverse(parsed);
        return parsed;
    }

    private static MatchMode inferMode(int[] score) {
        if (score == null) {
            return MatchMode.OTHER;
        }
        int max = Math.max(score[0], score[1]);
        if (max >= 13) {
            return MatchMode.COMPETITIVE;
        }
        if (max <= 5) {
            return MatchMode.SWIFTPLAY;
        }
        return MatchMode.OTHER;
    }

    private static boolean isOvertime(MatchMode mode, int roundsFor, int roundsAgainst) {
        if (mode == MatchMode.COMPETITIVE) {
            return (roundsFor + roundsAgainst) >= 25;
        }
        return mode == MatchMode.SWIFTPLAY && (roundsFor + roundsAgainst) >= 9;
    }
}
