package dev.valgorithm.ingestion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class CsvParsersTest {

    private static final Instant ANCHOR = Instant.parse("2026-12-31T18:00:00Z");

    @Test
    void r6ParserHandlesDirtyRowsRollbackAndSignedDeltas() throws IOException {
        Path fixture = Path.of("src", "test", "resources", "fixtures", "r6_sample.csv");
        R6TrackerCsvParser parser = new R6TrackerCsvParser(fixture, ANCHOR);
        List<MatchRecord> matches = parser.load("TestR6");

        assertEquals(8, matches.size());
        // Oldest match first (chronological order)
        MatchRecord oldest = matches.get(0);
        assertEquals(GameTitle.R6_SIEGE, oldest.game());
        assertEquals("Villa", oldest.mapName());
        assertEquals(MatchResult.WIN, oldest.stats().result());
        assertEquals(67, oldest.stats().rpDelta());
        assertEquals(66.7, oldest.stats().hsPct());
        assertFalse(oldest.stats().dirty());

        // Blank map / blank score row ("3v3")
        MatchRecord blankScore = matches.get(1);
        assertEquals("Chalet", blankScore.mapName());
        assertNull(blankScore.roundsFor());
        assertTrue(blankScore.stats().dirty());

        // Rollback row
        MatchRecord rollback = matches.get(3);
        assertEquals(MatchResult.ROLLBACK, rollback.stats().result());
        assertNull(rollback.mapName());
        assertEquals(37, rollback.stats().rpDelta());
        assertNull(rollback.stats().kills());
        assertTrue(rollback.stats().dirty());

        // Signed negative RP delta + overtime 5:4
        MatchRecord otWin = matches.get(5);
        assertEquals(47, otWin.stats().rpDelta());
        assertTrue(otWin.overtime());

        MatchRecord newest = matches.get(7);
        assertEquals(-23, newest.stats().rpDelta());
        assertEquals(MatchResult.LOSS, newest.stats().result());

        // Strictly chronological
        for (int i = 1; i < matches.size(); i++) {
            assertTrue(!matches.get(i).playedAt().isBefore(matches.get(i - 1).playedAt()));
        }
    }

    @Test
    void valorantParserHandlesSwiftplayAndCompetitiveOvertime() throws IOException {
        Path fixture = Path.of("src", "test", "resources", "fixtures", "valorant_sample.csv");
        ValorantTrackerCsvParser parser = new ValorantTrackerCsvParser(fixture, ANCHOR);
        List<MatchRecord> matches = parser.load("TestVal");

        assertEquals(6, matches.size());

        MatchRecord compLoss = matches.get(0);
        assertEquals(MatchMode.COMPETITIVE, compLoss.mode());
        assertEquals(9, compLoss.roundsFor());
        assertEquals(13, compLoss.roundsAgainst());
        assertFalse(compLoss.overtime());
        assertEquals(-34, compLoss.stats().ddDelta());
        assertEquals(22.0, compLoss.stats().hsPct());

        MatchRecord compOt = matches.get(1);
        assertEquals(MatchMode.COMPETITIVE, compOt.mode());
        assertEquals(14, compOt.roundsFor());
        assertEquals(12, compOt.roundsAgainst());
        assertTrue(compOt.overtime());

        MatchRecord swiftOt = matches.get(3);
        assertEquals(MatchMode.SWIFTPLAY, swiftOt.mode());
        assertEquals(5, swiftOt.roundsFor());
        assertEquals(4, swiftOt.roundsAgainst());
        assertTrue(swiftOt.overtime());
        assertEquals("1v1 Clutch", swiftOt.stats().badges());

        MatchRecord newest = matches.get(5);
        assertEquals(MatchMode.SWIFTPLAY, newest.mode());
        assertEquals(284, newest.stats().acs());
        assertEquals(345.91, newest.stats().trs());
    }

    @Test
    void emptyCsvReturnsEmptyList() {
        assertTrue(new R6TrackerCsvParser("when,map\n", ANCHOR).load("P").isEmpty());
        assertTrue(new ValorantTrackerCsvParser("", ANCHOR).load("P").isEmpty());
    }

    @Test
    void relativeTimeParserSupportsAllUnitsAndBundledRealDatasetsParseCleanly() throws IOException {
        assertEquals(ANCHOR.minusSeconds(5), RelativeTimeParser.parse("just now", ANCHOR, 5));
        assertEquals(ANCHOR.minusSeconds(45), RelativeTimeParser.parse("45s ago", ANCHOR, 0));
        assertEquals(ANCHOR.minusSeconds(365L * 86400L), RelativeTimeParser.parse("1yr ago", ANCHOR, 0));
        assertEquals(
            Instant.parse("2026-10-01T12:00:00Z"),
            RelativeTimeParser.parse("2026-10-01T12:00:00Z", ANCHOR, 0)
        );

        Path r6Real = Path.of("src", "main", "resources", "samples", "r6_ranked_267.csv");
        Path valReal = Path.of("src", "main", "resources", "samples", "valorant_swiftplay_125.csv");
        List<MatchRecord> r6Matches = new R6TrackerCsvParser(r6Real, ANCHOR).load("RealR6");
        List<MatchRecord> valMatches = new ValorantTrackerCsvParser(valReal, ANCHOR).load("RealVal");
        assertEquals(267, r6Matches.size());
        assertEquals(125, valMatches.size());
        for (int i = 1; i < r6Matches.size(); i++) {
            assertFalse(r6Matches.get(i).playedAt().isBefore(r6Matches.get(i - 1).playedAt()));
        }
        for (int i = 1; i < valMatches.size(); i++) {
            assertFalse(valMatches.get(i).playedAt().isBefore(valMatches.get(i - 1).playedAt()));
        }
    }
}
