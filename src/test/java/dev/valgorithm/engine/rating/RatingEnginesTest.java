package dev.valgorithm.engine.rating;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class RatingEnginesTest {

    @Test
    void glicko2MatchesMarkGlickman2012OracleExactly() {
        Glicko2RatingEngine engine = new Glicko2RatingEngine(0.5);
        Glicko2RatingEngine.RatingState initial = new Glicko2RatingEngine.RatingState(1500.0, 200.0, 0.06);
        List<Glicko2RatingEngine.OpponentResult> period = List.of(
            new Glicko2RatingEngine.OpponentResult(1400.0, 30.0, 1.0),
            new Glicko2RatingEngine.OpponentResult(1550.0, 100.0, 0.0),
            new Glicko2RatingEngine.OpponentResult(1700.0, 300.0, 0.0)
        );

        Glicko2RatingEngine.RatingState updated = engine.update(initial, period);
        assertEquals(1464.06, updated.rating(), 0.02);
        assertEquals(151.52, updated.rd(), 0.02);
        assertEquals(0.05999, updated.volatility(), 0.0001);
    }

    @Test
    void glicko2IncreasesRdWhenInactive() {
        Glicko2RatingEngine engine = new Glicko2RatingEngine();
        Glicko2RatingEngine.RatingState initial = new Glicko2RatingEngine.RatingState(1500.0, 200.0, 0.06);
        Glicko2RatingEngine.RatingState inactive = engine.update(initial, List.of());
        assertEquals(1500.0, inactive.rating(), 1e-9);
        assertTrue(inactive.rd() > initial.rd());
        assertEquals(0.06, inactive.volatility(), 1e-9);
        assertEquals(0.5, engine.expectedScore(initial, 1500.0, 200.0), 1e-6);
    }

    @Test
    void eloExpectedScoreAndMovScaling() {
        EloRatingEngine plain = new EloRatingEngine(32.0, false);
        EloRatingEngine mov = new EloRatingEngine(32.0, true);

        assertEquals(0.5, plain.expectedScore(1500.0, 1500.0), 1e-9);
        assertTrue(plain.expectedScore(1600.0, 1400.0) > 0.75);

        double closeWin = mov.updateRating(1500.0, 1500.0, 1.0, 2);
        double blowoutWin = mov.updateRating(1500.0, 1500.0, 1.0, 10);
        assertTrue(blowoutWin > closeWin);
        assertTrue(plain.updateRating(1500.0, 1500.0, 0.0, 5) < 1500.0);

        // Extreme underdog upset (-3000 rating gap) must remain finite & strictly positive gain
        double extremeUpset = mov.updateRating(500.0, 3500.0, 1.0, 13);
        assertTrue(Double.isFinite(extremeUpset) && extremeUpset > 500.0,
            "Extreme underdog MOV update must stay finite and positive, got " + extremeUpset);

        assertThrows(IllegalArgumentException.class, () -> new EloRatingEngine(0.0, false));
        assertThrows(IllegalArgumentException.class, () -> new Glicko2RatingEngine(0.0));
    }
}
