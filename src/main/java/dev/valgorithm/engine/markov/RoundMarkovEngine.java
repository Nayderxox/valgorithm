package dev.valgorithm.engine.markov;

import dev.valgorithm.domain.Side;

/**
 * Exact backward-induction Markov chain over acyclic round states
 * {@code (aliveA in 0..5, aliveB in 0..5, objectivePlanted)}.
 *
 * <p>Team A is the attacking team when {@code sideA == Side.ATTACK}, defending otherwise.
 */
public final class RoundMarkovEngine {

    private static final double BASE_PLANT_PROB_PER_DUEL_ATT_FAVOUR = 0.22;
    private static final double PLANTED_TIME_PRESSURE_BONUS = 0.14;
    private static final double POST_PLANT_DEFUSE_SUCCESS_PROB = 0.80;
    private static final double SIDE_DEFENSE_BONUS = 0.08;
    private static final double LOADOUT_LOGIT_SCALE = 2.6;

    public double duelWinProbA(
        double skillDiffLogit,
        Side sideA,
        double loadoutA,
        double loadoutB,
        double tiltLogitPenaltyA
    ) {
        double sideBias = sideA == Side.DEFENSE ? SIDE_DEFENSE_BONUS : -SIDE_DEFENSE_BONUS;
        double loadoutTerm = (loadoutA - loadoutB) * LOADOUT_LOGIT_SCALE;
        double z = skillDiffLogit + sideBias + loadoutTerm - tiltLogitPenaltyA;
        return clamp01(1.0 / (1.0 + Math.exp(-z)));
    }

    public double roundWinProbability(
        int startAliveA,
        int startAliveB,
        boolean startPlanted,
        double skillDiffLogit,
        Side sideA,
        double loadoutA,
        double loadoutB,
        double tiltLogitPenaltyA
    ) {
        if (startAliveA < 0 || startAliveA > 5 || startAliveB < 0 || startAliveB > 5) {
            throw new IllegalArgumentException("Alive counts must be in [0, 5]");
        }
        double pKillA = duelWinProbA(skillDiffLogit, sideA, loadoutA, loadoutB, tiltLogitPenaltyA);
        // Exact attacker-defender duality post-plant:
        // Attacker gains PLANTED_TIME_PRESSURE_BONUS * (1 - pKillAtt); defender gets exact complement.
        double pKillAPlanted = clamp01(
            sideA == Side.ATTACK
                ? pKillA + PLANTED_TIME_PRESSURE_BONUS * (1.0 - pKillA)
                : pKillA * (1.0 - PLANTED_TIME_PRESSURE_BONUS)
        );
        double pKillBPlanted = 1.0 - pKillAPlanted;

        // dp[a][b][planted] where planted=0 (unplanted), 1 (planted)
        double[][][] dp = new double[6][6][2];

        for (int a = 0; a <= 5; a++) {
            for (int b = 0; b <= 5; b++) {
                // Terminal conditions (exact attacker-defender symmetry)
                if (b == 0 && a > 0) {
                    dp[a][b][0] = 1.0;
                    // If A is ATTACK and eliminated all defenders post-plant -> 1.0.
                    // If A is DEFENSE and eliminated all attackers post-plant -> defuse probability.
                    dp[a][b][1] = sideA == Side.ATTACK ? 1.0 : POST_PLANT_DEFUSE_SUCCESS_PROB;
                    continue;
                }
                if (a == 0) {
                    if (b == 0) {
                        dp[a][b][0] = 0.5;
                        dp[a][b][1] = sideA == Side.ATTACK ? 1.0 : 0.0;
                    } else {
                        // All of Team A eliminated while Team B has >= 1 player alive.
                        dp[a][b][0] = 0.0;
                        // If A is ATTACK, dead attackers still win when defenders fail to defuse in time.
                        // If A is DEFENSE, all defenders are dead post-plant -> attackers win with probability 1.0.
                        dp[a][b][1] = sideA == Side.ATTACK ? (1.0 - POST_PLANT_DEFUSE_SUCCESS_PROB) : 0.0;
                    }
                    continue;
                }

                // Solve planted=1 first (no transition back to planted=0).
                dp[a][b][1] = pKillAPlanted * dp[a][b - 1][1] + pKillBPlanted * dp[a - 1][b][1];

                // Unplanted state: chance objective gets planted before next duel (symmetric by attacker advantage).
                int attAlive = sideA == Side.ATTACK ? a : b;
                int defAlive = sideA == Side.ATTACK ? b : a;
                double plantProb = attAlive > defAlive
                    ? BASE_PLANT_PROB_PER_DUEL_ATT_FAVOUR
                    : BASE_PLANT_PROB_PER_DUEL_ATT_FAVOUR * 0.5;
                double nextUnplanted = pKillA * dp[a][b - 1][0] + (1.0 - pKillA) * dp[a - 1][b][0];
                dp[a][b][0] = (1.0 - plantProb) * nextUnplanted + plantProb * dp[a][b][1];
            }
        }
        return clamp01(dp[startAliveA][startAliveB][startPlanted ? 1 : 0]);
    }

    private static double clamp01(double value) {
        if (value <= 0.0) {
            return 0.0;
        }
        if (value >= 1.0) {
            return 1.0;
        }
        return value;
    }
}
