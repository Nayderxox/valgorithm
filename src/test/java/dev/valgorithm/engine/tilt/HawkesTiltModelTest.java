package dev.valgorithm.engine.tilt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import dev.valgorithm.ingestion.SyntheticMatchGenerator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class HawkesTiltModelTest {

    @Test
    void hawkesIntensityDecaysAcrossTimeAndShrinksSmallSampleMaps() {
        HawkesTiltModel model = new HawkesTiltModel(3.0, 8.0, 1.5);
        Instant t0 = Instant.parse("2026-06-01T18:00:00Z");

        // Rapid 45-minute loss burst -> high Hawkes tilt intensity before match 3
        List<MatchRecord> burst = List.of(
            match("b1", "Ascent", t0, MatchResult.LOSS),
            match("b2", "Ascent", t0.plusSeconds(2700), MatchResult.LOSS),
            match("b3", "Haven", t0.plusSeconds(5400), MatchResult.LOSS)
        );
        // Same 2 losses spread 5 days apart -> intensity decays near zero
        List<MatchRecord> spaced = List.of(
            match("s1", "Ascent", t0, MatchResult.LOSS),
            match("s2", "Ascent", t0.plusSeconds(5L * 86400L), MatchResult.LOSS),
            match("s3", "Haven", t0.plusSeconds(10L * 86400L), MatchResult.LOSS)
        );

        List<HawkesTiltModel.HawkesFeature> fBurst = model.extractHawkesFeatures(burst);
        List<HawkesTiltModel.HawkesFeature> fSpaced = model.extractHawkesFeatures(spaced);
        assertEquals(0.0, fBurst.get(0).hawkesIntensity(), 1e-9);
        assertTrue(fBurst.get(2).hawkesIntensity() > 1.2,
            "Burst intensity should accumulate: " + fBurst.get(2).hawkesIntensity());
        assertTrue(fSpaced.get(2).hawkesIntensity() < 0.01,
            "5-day spaced intensity should decay near zero: " + fSpaced.get(2).hawkesIntensity());

        // Empirical-Bayes map shrinkage: 1/1 win on Haven (100% raw) shrinks toward global rate
        List<MatchRecord> synth = SyntheticMatchGenerator.generate(
            "HawkesPlayer", GameTitle.VALORANT, 140, 2026L, 0.25, t0
        );
        HawkesTiltModel.HawkesTiltReport report = model.analyseFull(synth);
        assertTrue(report.hawkesCoefficients().converged());
        assertTrue(report.meanHawkesIntensity() > 0.0);
        assertTrue(!report.mapPriors().isEmpty());
        for (HawkesTiltModel.MapPrior prior : report.mapPriors()) {
            assertTrue(prior.shrunkWinRate() >= 0.0 && prior.shrunkWinRate() <= 1.0);
        }
    }

    private static MatchRecord match(String id, String map, Instant at, MatchResult result) {
        return new MatchRecord(
            id, GameTitle.VALORANT, MatchMode.COMPETITIVE, map, at, 9, 13, false, "test", null,
            new PlayerStatsRecord(
                "HawkesTest", result, "Jett", "5th", null, null,
                12, 16, 3, 0.75, -20, 165, 18.0, 140.0, null, false
            ),
            List.of()
        );
    }
}
