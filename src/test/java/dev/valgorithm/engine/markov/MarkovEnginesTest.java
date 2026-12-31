package dev.valgorithm.engine.markov;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.Side;
import org.junit.jupiter.api.Test;

class MarkovEnginesTest {

    @Test
    void roundMarkovSatisfiesBoundsAndMonotonicity() {
        RoundMarkovEngine round = new RoundMarkovEngine();
        double pEvenDef = round.roundWinProbability(5, 5, false, 0.0, Side.DEFENSE, 0.5, 0.5, 0.0);
        double pEvenAtt = round.roundWinProbability(5, 5, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0);
        assertTrue(pEvenDef > 0.0 && pEvenDef < 1.0);
        assertTrue(pEvenAtt > 0.0 && pEvenAtt < 1.0);

        // Equal duel probability with neutral side logic: check skill monotonicity
        double pLowerSkill = round.roundWinProbability(5, 5, false, -0.5, Side.ATTACK, 0.5, 0.5, 0.0);
        double pHigherSkill = round.roundWinProbability(5, 5, false, 0.5, Side.ATTACK, 0.5, 0.5, 0.0);
        assertTrue(pHigherSkill > pEvenAtt && pEvenAtt > pLowerSkill);

        // Alive advantage monotonicity
        double p5v3 = round.roundWinProbability(5, 3, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0);
        double p3v5 = round.roundWinProbability(3, 5, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0);
        assertTrue(p5v3 > pEvenAtt && pEvenAtt > p3v5);

        // Loadout & tilt monotonicity
        double pEco = round.roundWinProbability(5, 5, false, 0.0, Side.ATTACK, 0.28, 0.50, 0.0);
        double pTilted = round.roundWinProbability(5, 5, false, 0.0, Side.ATTACK, 0.50, 0.50, 0.35);
        assertTrue(pEco < pEvenAtt);
        assertTrue(pTilted < pEvenAtt);

        // Terminal bounds (including exact post-plant physics)
        assertEquals(1.0, round.roundWinProbability(2, 0, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(0.0, round.roundWinProbability(0, 2, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(0.0, round.roundWinProbability(0, 2, true, 0.0, Side.DEFENSE, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(0.20, round.roundWinProbability(0, 2, true, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(0.80, round.roundWinProbability(2, 0, true, 0.0, Side.DEFENSE, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(1.0, round.roundWinProbability(2, 0, true, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);

        // Strict attacker-defender duality across ALL 72 states: P_att(a, b) + P_def(b, a) == 1.0
        for (int a = 0; a <= 5; a++) {
            for (int b = 0; b <= 5; b++) {
                for (boolean planted : new boolean[] {false, true}) {
                    double pAtt = round.roundWinProbability(a, b, planted, 0.35, Side.ATTACK, 0.55, 0.45, 0.0);
                    double pDef = round.roundWinProbability(b, a, planted, -0.35, Side.DEFENSE, 0.45, 0.55, 0.0);
                    assertEquals(1.0, pAtt + pDef, 1e-12,
                        "Duality violated at a=" + a + ", b=" + b + ", planted=" + planted);
                }
            }
        }
        assertThrows(IllegalArgumentException.class,
            () -> round.roundWinProbability(6, 5, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0));
    }

    @Test
    void matchMarkovSymmetryAndClosedFormOvertime() {
        MatchMarkovEngine match = new MatchMarkovEngine();

        assertEquals(0.5, match.overtimeWinProbability(0.5, 0.5), 1e-9);
        double pA = 0.55;
        double pD = 0.60;
        double expectedOt = (pA * pD) / (1.0 - pA * (1.0 - pD) - (1.0 - pA) * pD);
        assertEquals(expectedOt, match.overtimeWinProbability(pA, pD), 1e-9);

        assertEquals(0.5, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 0, 0, 0.5, 0.5, true), 1e-9);
        assertEquals(0.5, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_SWIFTPLAY, 0, 0, 0.5, 0.5, true), 1e-9);
        assertEquals(0.5, match.matchWinProbability(MatchMarkovEngine.Format.R6_RANKED, 0, 0, 0.5, 0.5, false), 1e-9);

        assertEquals(expectedOt,
            match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 12, 12, pA, pD, true), 1e-9);
        // Active win-by-2 OT scores (13-12 and 14-13) must NOT return 1.0 or throw AIOOBE!
        double otMatchPoint = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 13, 12, pA, pD, true);
        assertEquals(pD + (1.0 - pD) * expectedOt, otMatchPoint, 1e-9);
        double deepOt = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 14, 13, pA, pD, true);
        assertEquals(otMatchPoint, deepOt, 1e-9);

        // Swiftplay 4-4 is sudden-death (single round), NOT infinite win-by-2 OT
        assertEquals(pD,
            match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_SWIFTPLAY, 4, 4, pA, pD, true), 1e-9);
        // R6 Ranked 4-3 is OT match point (FT5), NOT finished
        double r6OtMp = match.matchWinProbability(MatchMarkovEngine.Format.R6_RANKED, 4, 3, pA, pD, true);
        assertTrue(r6OtMp > 0.5 && r6OtMp < 1.0);
        assertEquals(1.0, match.matchWinProbability(MatchMarkovEngine.Format.R6_RANKED, 5, 3, pA, pD, true), 1e-9);

        // Invert match probability back to round probability accurately
        double roundP = match.invertMatchProbToRoundProb(MatchMarkovEngine.Format.VALORANT_COMP, 0.65);
        assertEquals(0.65,
            match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 0, 0, roundP, roundP, true), 1e-6);

        assertEquals(1.0, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 13, 10, 0.5, 0.5, true), 1e-9);
        assertEquals(0.0, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 10, 13, 0.5, 0.5, true), 1e-9);

        double ahead = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 10, 4, 0.5, 0.5, true);
        double behind = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 4, 10, 0.5, 0.5, true);
        assertTrue(ahead > 0.85 && behind < 0.15);
    }
}
