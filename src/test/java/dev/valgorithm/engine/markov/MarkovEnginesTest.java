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

        // Terminal bounds
        assertEquals(1.0, round.roundWinProbability(2, 0, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);
        assertEquals(0.0, round.roundWinProbability(0, 2, false, 0.0, Side.ATTACK, 0.5, 0.5, 0.0), 1e-9);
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
        assertEquals(1.0, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 13, 10, 0.5, 0.5, true), 1e-9);
        assertEquals(0.0, match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 10, 13, 0.5, 0.5, true), 1e-9);

        double ahead = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 10, 4, 0.5, 0.5, true);
        double behind = match.matchWinProbability(MatchMarkovEngine.Format.VALORANT_COMP, 4, 10, 0.5, 0.5, true);
        assertTrue(ahead > 0.85 && behind < 0.15);
    }
}
