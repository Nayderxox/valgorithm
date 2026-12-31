package dev.valgorithm.engine.markov;

/**
 * Exact match win probability calculator via dynamic programming over match score
 * plus closed-form win-by-2 overtime probability.
 *
 * <p>Closed-form OT formula:
 * {@code P(win OT) = (pA * pD) / (1 - pA * (1 - pD) - (1 - pA) * pD)}.
 */
public final class MatchMarkovEngine {

    public enum Format {
        VALORANT_COMP(13),
        VALORANT_SWIFTPLAY(5),
        R6_RANKED(4);

        private final int targetRounds;

        Format(int targetRounds) {
            this.targetRounds = targetRounds;
        }

        public int targetRounds() {
            return targetRounds;
        }
    }

    public double overtimeWinProbability(double pAttackRound, double pDefenseRound) {
        double pA = clamp01(pAttackRound);
        double pD = clamp01(pDefenseRound);
        double num = pA * pD;
        double den = 1.0 - pA * (1.0 - pD) - (1.0 - pA) * pD;
        if (den <= 1e-12) {
            return 0.5;
        }
        return clamp01(num / den);
    }

    public double matchWinProbability(
        Format format,
        int scoreA,
        int scoreB,
        double pAttackRound,
        double pDefenseRound,
        boolean startsOnAttack
    ) {
        int target = format.targetRounds();
        double pA = clamp01(pAttackRound);
        double pD = clamp01(pDefenseRound);

        if (scoreA >= target && scoreA - scoreB >= 2) {
            return 1.0;
        }
        if (scoreB >= target && scoreB - scoreA >= 2) {
            return 0.0;
        }
        if (scoreA == target - 1 && scoreB == target - 1) {
            return overtimeWinProbability(pA, pD);
        }

        int halfRounds = target - 1;
        double[][] dp = new double[target + 1][target + 1];
        // Fill base boundaries
        for (int a = target; a >= 0; a--) {
            for (int b = target; b >= 0; b--) {
                if (a == target && b < target) {
                    dp[a][b] = 1.0;
                } else if (b == target && a < target) {
                    dp[a][b] = 0.0;
                } else if (a == target - 1 && b == target - 1) {
                    dp[a][b] = overtimeWinProbability(pA, pD);
                }
            }
        }

        for (int a = target - 1; a >= scoreA; a--) {
            for (int b = target - 1; b >= scoreB; b--) {
                if (a == target - 1 && b == target - 1) {
                    continue;
                }
                int roundsPlayed = a + b;
                boolean onAttack = (roundsPlayed < halfRounds) == startsOnAttack;
                double pWin = onAttack ? pA : pD;
                dp[a][b] = pWin * dp[a + 1][b] + (1.0 - pWin) * dp[a][b + 1];
            }
        }
        return clamp01(dp[scoreA][scoreB]);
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
