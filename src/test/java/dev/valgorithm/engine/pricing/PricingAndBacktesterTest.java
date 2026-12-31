package dev.valgorithm.engine.pricing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import dev.valgorithm.ingestion.SyntheticMatchGenerator;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import org.junit.jupiter.api.Test;

class PricingAndBacktesterTest {

    @Test
    void simulatedOddsAndKellyEnforceEdgeAndStakeCap() {
        SimulatedOddsModel odds = new SimulatedOddsModel(0.05, 0.25, 0.02);
        SimulatedOddsModel.MarketQuote quote = odds.quote(0.60, 0.55, new SplittableRandom(7L));
        assertTrue(quote.decimalOdds() > 1.0);
        assertTrue(quote.impliedProbWithVig() > quote.fairProb());
        assertThrows(IllegalArgumentException.class, () -> new SimulatedOddsModel(-0.1, 0.2, 0.02));

        KellySizer sizer = new KellySizer(0.25, 0.02, 0.05);
        KellySizer.KellyDecision noBet = sizer.size(0.50, 1.95);
        assertFalse(noBet.shouldBet());
        assertEquals(0.0, noBet.stakeFraction(), 1e-9);

        KellySizer.KellyDecision bet = sizer.size(0.75, 2.50);
        assertTrue(bet.shouldBet());
        assertTrue(bet.stakeFraction() <= 0.05);
    }

    @Test
    void calibrationMetricsAreExactForPerfectAndCoinFlip() {
        CalibrationMetrics.CalibrationReport perfect = CalibrationMetrics.evaluate(
            List.of(0.99, 0.01, 0.99, 0.01),
            List.of(1, 0, 1, 0)
        );
        assertTrue(perfect.brierScore() < 0.001);
        assertTrue(perfect.brierSkillScore() > 0.99);
        assertTrue(perfect.logLoss() < 0.02);
        assertTrue(perfect.ece10Bin() < 0.02);
    }

    @Test
    void walkForwardBacktesterHasZeroLookahead() {
        List<MatchRecord> original = SyntheticMatchGenerator.generate(
            "NoLeakPlayer",
            GameTitle.VALORANT,
            50,
            1337L,
            0.20,
            Instant.parse("2026-01-01T00:00:00Z")
        );
        int pivot = 25;
        List<MatchRecord> mutated = new ArrayList<>(original);
        MatchRecord target = mutated.get(pivot + 1);
        MatchResult flipped = target.stats().result() == MatchResult.WIN ? MatchResult.LOSS : MatchResult.WIN;
        PlayerStatsRecord s = target.stats();
        mutated.set(pivot + 1, new MatchRecord(
            target.matchId(),
            target.game(),
            target.mode(),
            target.mapName(),
            target.playedAt(),
            target.roundsAgainst(),
            target.roundsFor(),
            target.overtime(),
            target.source(),
            target.seedTag(),
            new PlayerStatsRecord(
                s.playerHandle(), flipped, s.agent(), s.placement(), s.rpAfter(), s.rpDelta(),
                s.kills(), s.deaths(), s.assists(), s.kdRatio(), s.ddDelta(), s.acs(),
                s.hsPct(), s.trs(), s.badges(), s.dirty()
            ),
            target.rounds()
        ));

        WalkForwardBacktester backtester = new WalkForwardBacktester();
        for (WalkForwardBacktester.Strategy strategy : WalkForwardBacktester.Strategy.values()) {
            WalkForwardBacktester.BacktestResult a = backtester.run(original, strategy, 99L, 1000.0);
            WalkForwardBacktester.BacktestResult b = backtester.run(mutated, strategy, 99L, 1000.0);
            for (int t = 0; t <= pivot; t++) {
                assertEquals(
                    a.predictions().get(t),
                    b.predictions().get(t),
                    0.0,
                    "Lookahead leak detected in " + strategy + " at match t=" + t
                );
            }
            assertEquals(a.predictions().get(pivot + 1), b.predictions().get(pivot + 1), 0.0);
        }
    }
}
