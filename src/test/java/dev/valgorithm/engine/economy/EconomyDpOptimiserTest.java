package dev.valgorithm.engine.economy;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.EconomyAction;
import dev.valgorithm.domain.Side;
import org.junit.jupiter.api.Test;

class EconomyDpOptimiserTest {

    @Test
    void economyRulesEnforceCapsAndLossTiers() {
        assertEquals(1900, ValorantEconomyRules.lossReward(0));
        assertEquals(2400, ValorantEconomyRules.lossReward(1));
        assertEquals(2900, ValorantEconomyRules.lossReward(2));
        assertEquals(9000, ValorantEconomyRules.nextCredits(8500, EconomyAction.ECO, true, 0, true));
        assertEquals(2, ValorantEconomyRules.nextLossTier(1, false));
        // Valorant resets consecutive loss bonus to tier 0 on any round win
        assertEquals(0, ValorantEconomyRules.nextLossTier(2, true));
    }

    @Test
    void dpRunsUnder25MsAndNeverRecommendsEcoOnFinalRoundOrMatchPoint() {
        EconomyDpOptimiser optimiser = new EconomyDpOptimiser();

        EconomyDpOptimiser.EconomyRecommendation finalHalf = optimiser.recommend(
            3200, 1, 6, 5, 1, Side.ATTACK, 0.0
        );
        assertNotEquals(EconomyAction.ECO, finalHalf.bestAction());
        assertTrue(finalHalf.computeMicros() < 25_000L,
            "Expected < 25ms, got " + finalHalf.computeMicros() + "us");

        EconomyDpOptimiser.EconomyRecommendation matchPoint = optimiser.recommend(
            3200, 0, 11, 12, 5, Side.DEFENSE, 0.0
        );
        assertNotEquals(EconomyAction.ECO, matchPoint.bestAction());

        EconomyDpOptimiser.EconomyRecommendation fullHorizon = optimiser.recommend(
            4500, 0, 2, 2, 12, Side.ATTACK, 0.1
        );
        assertTrue(fullHorizon.computeMicros() < 25_000L,
            "Full 12-round DP exceeded 25ms: " + fullHorizon.computeMicros() + "us");
        assertTrue(fullHorizon.actionEvs().containsKey(fullHorizon.bestAction()));
        // Expected value MUST be a bounded match win probability in [0, 1] even when far ahead
        assertTrue(fullHorizon.expectedValue() >= 0.0 && fullHorizon.expectedValue() <= 1.0);

        EconomyDpOptimiser.EconomyRecommendation bigLead = optimiser.recommend(
            6000, 0, 11, 2, 11, Side.ATTACK, 0.5
        );
        assertTrue(bigLead.expectedValue() >= 0.0 && bigLead.expectedValue() <= 1.0,
            "DP match win prob must remain <= 1.0, got " + bigLead.expectedValue());
    }

    @Test
    void nashEconomySolverFindsLowExploitabilityMixedEquilibrium() {
        NashEconomySolver solver = new NashEconomySolver();
        // Warmup then measure
        solver.solve(3000, 1, 4000, 0, 4, Side.ATTACK, 0.0);
        NashEconomySolver.NashRecommendation eq = solver.solve(3000, 1, 4000, 0, 6, Side.ATTACK, 0.0);

        assertTrue(eq.equilibriumWinRate() > 0.0 && eq.equilibriumWinRate() < 1.0);
        assertTrue(eq.exploitabilityGap() < 0.02,
            "Nash exploitability gap too high: " + eq.exploitabilityGap());
        assertTrue(eq.computeMicros() < 40_000L,
            "Saddle-point fast path should keep Nash latency < 40ms, got " + eq.computeMicros() + "us");
        double sumA = eq.teamAMixedStrategy().values().stream().mapToDouble(Double::doubleValue).sum();
        double sumB = eq.teamBMixedStrategy().values().stream().mapToDouble(Double::doubleValue).sum();
        assertEquals(1.0, sumA, 0.01);
        assertEquals(1.0, sumB, 0.01);

        // Verify CFR+/Regret Matching on a true non-saddle mixed-strategy game (Matching Pennies)
        double[][] matchingPennies = {
            {1.0, -1.0},
            {-1.0, 1.0}
        };
        boolean[] both = {true, true};
        NashEconomySolver.StageEquilibrium mixed = NashEconomySolver.solveZeroSumMatrix(
            matchingPennies, both, both, 200
        );
        assertEquals(0.0, mixed.value(), 0.03);
        assertEquals(0.5, mixed.mixA()[0], 0.03);
        assertEquals(0.5, mixed.mixB()[0], 0.03);
        assertTrue(mixed.exploitabilityGap() < 0.04,
            "Matching Pennies exploitability too high: " + mixed.exploitabilityGap());

        // Final round of half with 4500 credits -> FULL_BUY dominates
        NashEconomySolver.NashRecommendation lastRound = solver.solve(4500, 0, 4500, 0, 1, Side.ATTACK, 0.0);
        assertEquals(EconomyAction.FULL_BUY, lastRound.primaryAction());

        // Verify Nash policy plugs cleanly into EconomyDpOptimiser
        EconomyDpOptimiser nashBackedDp = new EconomyDpOptimiser(
            new dev.valgorithm.engine.markov.RoundMarkovEngine(),
            new dev.valgorithm.engine.markov.MatchMarkovEngine(),
            solver.asOpponentPolicy(3000, 1, 4000, 0, Side.ATTACK, 0.0)
        );
        EconomyDpOptimiser.EconomyRecommendation rec = nashBackedDp.recommend(
            3000, 1, 6, 5, 4, Side.ATTACK, 0.0
        );
        assertTrue(rec.expectedValue() > 0.0 && rec.expectedValue() < 1.0);
    }
}
