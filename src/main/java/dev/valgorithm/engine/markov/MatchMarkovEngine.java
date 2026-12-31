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
        VALORANT_COMP(13, 12),
        VALORANT_SWIFTPLAY(5, 4),
        R6_RANKED(4, 3);

        private final int targetRounds;
        private final int halfRounds;

        Format(int targetRounds, int halfRounds) {
            this.targetRounds = targetRounds;
            this.halfRounds = halfRounds;
        }

        public int targetRounds() {
            return targetRounds;
        }

        public int halfRounds() {
            return halfRounds;
        }
    }

    public boolean isMatchOver(Format format, int scoreA, int scoreB) {
        return switch (format) {
            case VALORANT_COMP -> (scoreA >= 13 && scoreA - scoreB >= 2)
                || (scoreB >= 13 && scoreB - scoreA >= 2);
            case VALORANT_SWIFTPLAY -> scoreA >= 5 || scoreB >= 5;
            case R6_RANKED -> (scoreA >= 4 && scoreB <= 2)
                || (scoreB >= 4 && scoreA <= 2)
                || scoreA >= 5
                || scoreB >= 5;
        };
    }

    public boolean inferStartsOnAttack(Format format, int scoreA, int scoreB, boolean currentlyOnAttack) {
        int roundsPlayed = scoreA + scoreB;
        int half = format.halfRounds();
        if (format == Format.VALORANT_COMP && roundsPlayed >= 2 * half) {
            boolean evenOtRound = ((roundsPlayed - 2 * half) % 2) == 0;
            return evenOtRound ? currentlyOnAttack : !currentlyOnAttack;
        }
        if (format == Format.R6_RANKED && roundsPlayed >= 2 * half) {
            boolean evenOtRound = ((roundsPlayed - 2 * half) % 2) == 0;
            return evenOtRound ? currentlyOnAttack : !currentlyOnAttack;
        }
        return roundsPlayed < half ? currentlyOnAttack : !currentlyOnAttack;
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
        if (scoreA < 0 || scoreB < 0) {
            throw new IllegalArgumentException("Scores must be non-negative");
        }
        double pA = clamp01(pAttackRound);
        double pD = clamp01(pDefenseRound);

        return switch (format) {
            case VALORANT_COMP -> valorantCompWinProb(scoreA, scoreB, pA, pD, startsOnAttack);
            case VALORANT_SWIFTPLAY -> swiftplayWinProb(scoreA, scoreB, pA, pD, startsOnAttack);
            case R6_RANKED -> r6RankedWinProb(scoreA, scoreB, pA, pD, startsOnAttack);
        };
    }

    /**
     * Inverts match win probability at (0, 0) to the equivalent constant per-round win probability
     * for the given format via monotone bisection.
     */
    public double invertMatchProbToRoundProb(Format format, double targetMatchProb) {
        double target = clamp01(targetMatchProb);
        if (target <= 1e-9) {
            return 0.0;
        }
        if (target >= 1.0 - 1e-9) {
            return 1.0;
        }
        double lo = 0.0;
        double hi = 1.0;
        for (int iter = 0; iter < 40; iter++) {
            double mid = 0.5 * (lo + hi);
            double m = matchWinProbability(format, 0, 0, mid, mid, true);
            if (m < target) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return 0.5 * (lo + hi);
    }

    private double valorantCompWinProb(
        int scoreA,
        int scoreB,
        double pA,
        double pD,
        boolean startsOnAttack
    ) {
        if (scoreA >= 13 && scoreA - scoreB >= 2) {
            return 1.0;
        }
        if (scoreB >= 13 && scoreB - scoreA >= 2) {
            return 0.0;
        }
        double pOt = overtimeWinProbability(pA, pD);
        // Active win-by-2 overtime (12-12, 13-12, 14-13, 15-15, etc.)
        if (scoreA >= 12 && scoreB >= 12) {
            if (scoreA == scoreB) {
                return pOt;
            }
            // In each 2-round OT pair, first round uses startsOnAttack, second round swaps.
            boolean onAttack = (((scoreA + scoreB - 24) % 2) == 0) == startsOnAttack;
            double pNext = onAttack ? pA : pD;
            if (scoreA > scoreB) {
                return clamp01(pNext + (1.0 - pNext) * pOt);
            }
            return clamp01(pNext * pOt);
        }

        double[][] dp = new double[14][14];
        for (int a = 13; a >= 0; a--) {
            for (int b = 13; b >= 0; b--) {
                if (a == 13 && b <= 11) {
                    dp[a][b] = 1.0;
                } else if (b == 13 && a <= 11) {
                    dp[a][b] = 0.0;
                } else if (a == 12 && b == 12) {
                    dp[a][b] = pOt;
                }
            }
        }
        for (int a = 12; a >= scoreA; a--) {
            for (int b = 12; b >= scoreB; b--) {
                if (a == 12 && b == 12) {
                    continue;
                }
                boolean onAttack = ((a + b) < 12) == startsOnAttack;
                double pWin = onAttack ? pA : pD;
                dp[a][b] = pWin * dp[a + 1][b] + (1.0 - pWin) * dp[a][b + 1];
            }
        }
        return clamp01(dp[scoreA][scoreB]);
    }

    private double swiftplayWinProb(
        int scoreA,
        int scoreB,
        double pA,
        double pD,
        boolean startsOnAttack
    ) {
        if (scoreA >= 5) {
            return 1.0;
        }
        if (scoreB >= 5) {
            return 0.0;
        }
        // Swiftplay is strictly first-to-5 (half-switch at 4 rounds, sudden death at 4-4).
        double[][] dp = new double[6][6];
        for (int i = 0; i < 5; i++) {
            dp[5][i] = 1.0;
            dp[i][5] = 0.0;
        }
        for (int a = 4; a >= scoreA; a--) {
            for (int b = 4; b >= scoreB; b--) {
                boolean onAttack = ((a + b) < 4) == startsOnAttack;
                double pWin = onAttack ? pA : pD;
                dp[a][b] = pWin * dp[a + 1][b] + (1.0 - pWin) * dp[a][b + 1];
            }
        }
        return clamp01(dp[scoreA][scoreB]);
    }

    private double r6RankedWinProb(
        int scoreA,
        int scoreB,
        double pA,
        double pD,
        boolean startsOnAttack
    ) {
        if ((scoreA >= 4 && scoreB <= 2) || scoreA >= 5) {
            return 1.0;
        }
        if ((scoreB >= 4 && scoreA <= 2) || scoreB >= 5) {
            return 0.0;
        }
        // R6 Ranked: first-to-4 in regulation (3-round halves); 3-3 enters First-to-5 OT alternating sides.
        double[][] dp = new double[6][6];
        for (int a = 5; a >= 0; a--) {
            for (int b = 5; b >= 0; b--) {
                if ((a >= 4 && b <= 2) || a == 5) {
                    dp[a][b] = 1.0;
                } else if ((b >= 4 && a <= 2) || b == 5) {
                    dp[a][b] = 0.0;
                }
            }
        }
        for (int a = 4; a >= scoreA; a--) {
            for (int b = 4; b >= scoreB; b--) {
                if ((a >= 4 && b <= 2) || (b >= 4 && a <= 2)) {
                    continue;
                }
                int roundsPlayed = a + b;
                boolean onAttack = roundsPlayed < 6
                    ? (roundsPlayed < 3) == startsOnAttack
                    : (((roundsPlayed - 6) % 2) == 0) == startsOnAttack;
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
