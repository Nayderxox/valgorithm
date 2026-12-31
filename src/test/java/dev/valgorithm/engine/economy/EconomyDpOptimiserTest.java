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
        assertEquals(1, ValorantEconomyRules.nextLossTier(2, true));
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
}
