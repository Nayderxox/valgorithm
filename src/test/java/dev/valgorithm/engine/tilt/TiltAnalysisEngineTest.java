package dev.valgorithm.engine.tilt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.ingestion.SyntheticMatchGenerator;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class TiltAnalysisEngineTest {

    @Test
    void wilsonIntervalAndZTestBehaveProperly() {
        double[] ci = TiltAnalysisEngine.wilsonInterval95(50, 100);
        assertTrue(ci[0] > 0.40 && ci[0] < 0.41);
        assertTrue(ci[1] > 0.59 && ci[1] < 0.60);

        double[] empty = TiltAnalysisEngine.wilsonInterval95(0, 0);
        assertEquals(0.0, empty[0], 1e-9);
        assertEquals(0.0, empty[1], 1e-9);

        TiltAnalysisEngine.ZTestResult sig = TiltAnalysisEngine.twoSidedProportionZTest(70, 100, 35, 100);
        assertTrue(sig.significantAt005());
        assertTrue(sig.pValue() < 0.001);

        TiltAnalysisEngine.ZTestResult nosig = TiltAnalysisEngine.twoSidedProportionZTest(50, 100, 50, 100);
        assertEquals(1.0, nosig.pValue(), 1e-6);
    }

    @Test
    void irlsRecoversPlantedNegativeTiltWeight() {
        List<MatchRecord> matches = SyntheticMatchGenerator.generate(
            "TiltSubject",
            GameTitle.VALORANT,
            400,
            2026L,
            0.35,
            Instant.parse("2026-01-01T00:00:00Z")
        );

        TiltAnalysisEngine engine = new TiltAnalysisEngine();
        TiltAnalysisEngine.TiltReport report = engine.analyse(matches);

        assertEquals(5, report.buckets().size());
        assertTrue(report.coefficients().converged(),
            "IRLS did not converge: " + report.coefficients());
        assertTrue(report.coefficients().streakWeight() < 0.0,
            "Expected negative streak weight on planted-tilt dataset, got " + report.coefficients().streakWeight());
        double p = report.coefficients().predictProb(0.0, 3, 0.0);
        assertTrue(p > 0.0 && p < 1.0);
    }
}
