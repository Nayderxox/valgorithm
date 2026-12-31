package dev.valgorithm.ingestion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class SyntheticMatchGeneratorTest {

    private static final Instant START = Instant.parse("2026-01-01T12:00:00Z");

    @Test
    void generationIsDeterministicForSameSeed() {
        List<MatchRecord> a = SyntheticMatchGenerator.generate("Alpha", GameTitle.VALORANT, 25, 42L, 0.25, START);
        List<MatchRecord> b = SyntheticMatchGenerator.generate("Alpha", GameTitle.VALORANT, 25, 42L, 0.25, START);
        assertEquals(a, b);
    }

    @Test
    void valorantScoresFollowFt13WithWinBy2Overtime() {
        List<MatchRecord> matches = SyntheticMatchGenerator.generate("ValPlayer", GameTitle.VALORANT, 60, 1234L, 0.20, START);
        assertEquals(60, matches.size());
        for (MatchRecord m : matches) {
            assertEquals(MatchMode.COMPETITIVE, m.mode());
            assertFalse(m.rounds().isEmpty());
            int hi = Math.max(m.roundsFor(), m.roundsAgainst());
            int lo = Math.min(m.roundsFor(), m.roundsAgainst());
            assertTrue(hi >= 13);
            assertTrue(hi - lo >= 2);
            assertEquals(m.rounds().size(), m.roundsFor() + m.roundsAgainst());
        }
    }

    @Test
    void r6ScoresFollowFt4WithOvertime() {
        List<MatchRecord> matches = SyntheticMatchGenerator.generate("R6Player", GameTitle.R6_SIEGE, 40, 9999L, 0.20, START);
        assertEquals(40, matches.size());
        for (MatchRecord m : matches) {
            assertEquals(MatchMode.RANKED, m.mode());
            int hi = Math.max(m.roundsFor(), m.roundsAgainst());
            int lo = Math.min(m.roundsFor(), m.roundsAgainst());
            assertTrue(hi >= 4 && hi <= 5);
            assertTrue(lo <= 4);
        }
    }
}
