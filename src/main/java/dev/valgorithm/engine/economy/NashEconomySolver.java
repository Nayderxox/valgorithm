package dev.valgorithm.engine.economy;

import dev.valgorithm.domain.EconomyAction;
import dev.valgorithm.domain.Side;
import dev.valgorithm.engine.markov.RoundMarkovEngine;
import java.util.EnumMap;
import java.util.Map;

/**
 * Two-player zero-sum stochastic game (Markov Game) solver over the Valorant loss-bonus economy tree.
 *
 * <p>Solves mixed-strategy Nash equilibria at each joint state
 * {@code (remainingRounds, creditsBucketA, lossTierA, creditsBucketB, lossTierB)}
 * via Regret Matching (Hart &amp; Mas-Colell) over the exact stage payoff matrix, verifying
 * bounded exploitability gap.
 */
public final class NashEconomySolver {

    public static final int COARSE_BUCKET_SIZE = 1000;
    public static final int COARSE_MAX_BUCKET = ValorantEconomyRules.CREDIT_CAP / COARSE_BUCKET_SIZE; // 9
    public static final int MAX_NASH_HORIZON = 6;
    private static final int REGRET_ITERATIONS = 48;

    public record NashRecommendation(
        EconomyAction primaryAction,
        Map<EconomyAction, Double> teamAMixedStrategy,
        Map<EconomyAction, Double> teamBMixedStrategy,
        double equilibriumWinRate,
        double exploitabilityGap,
        long computeMicros
    ) {
        public NashRecommendation {
            teamAMixedStrategy = teamAMixedStrategy == null ? Map.of() : Map.copyOf(teamAMixedStrategy);
            teamBMixedStrategy = teamBMixedStrategy == null ? Map.of() : Map.copyOf(teamBMixedStrategy);
        }
    }

    private final RoundMarkovEngine roundMarkov;

    public NashEconomySolver(RoundMarkovEngine roundMarkov) {
        this.roundMarkov = roundMarkov;
    }

    public NashEconomySolver() {
        this(new RoundMarkovEngine());
    }

    public NashRecommendation solve(
        int creditsA,
        int lossTierA,
        int creditsB,
        int lossTierB,
        int remainingRoundsInHalf,
        Side sideA,
        double skillDiffLogit
    ) {
        long startNs = System.nanoTime();
        int rem = Math.max(1, Math.min(MAX_NASH_HORIZON, remainingRoundsInHalf));
        int bA0 = toCoarseBucket(creditsA);
        int bB0 = toCoarseBucket(creditsB);
        int tA0 = clampTier(lossTierA);
        int tB0 = clampTier(lossTierB);

        EconomyAction[] actions = EconomyAction.values();
        int k = actions.length;
        int buckets = COARSE_MAX_BUCKET + 1;
        int tiers = ValorantEconomyRules.MAX_LOSS_TIER + 1;

        // Precompute exact stage round win probability matrix pWin[aA][aB].
        double[][] pWin = new double[k][k];
        for (int i = 0; i < k; i++) {
            for (int j = 0; j < k; j++) {
                pWin[i][j] = roundMarkov.roundWinProbability(
                    5, 5, false, skillDiffLogit, sideA,
                    actions[i].baseLoadoutFactor(),
                    actions[j].baseLoadoutFactor(),
                    0.0
                );
            }
        }

        // Precompute coarse credit & loss-tier transitions for both sides.
        boolean aAttacker = sideA == Side.ATTACK;
        int[][][] nextAWin = new int[buckets][tiers][k];
        int[][][] nextALoss = new int[buckets][tiers][k];
        int[][][] nextBWin = new int[buckets][tiers][k];
        int[][][] nextBLoss = new int[buckets][tiers][k];
        int[] nextTierWin = new int[tiers];
        int[] nextTierLoss = new int[tiers];
        boolean[][] affordable = new boolean[buckets][k];

        for (int t = 0; t < tiers; t++) {
            nextTierWin[t] = ValorantEconomyRules.nextLossTier(t, true);
            nextTierLoss[t] = ValorantEconomyRules.nextLossTier(t, false);
        }
        for (int b = 0; b < buckets; b++) {
            int cred = bucketMidCredits(b);
            for (int a = 0; a < k; a++) {
                affordable[b][a] = ValorantEconomyRules.canAfford(cred, actions[a]);
                for (int t = 0; t < tiers; t++) {
                    nextAWin[b][t][a] = toCoarseBucket(
                        ValorantEconomyRules.nextCredits(cred, actions[a], true, t, aAttacker)
                    );
                    nextALoss[b][t][a] = toCoarseBucket(
                        ValorantEconomyRules.nextCredits(cred, actions[a], false, t, false)
                    );
                    nextBWin[b][t][a] = toCoarseBucket(
                        ValorantEconomyRules.nextCredits(cred, actions[a], true, t, !aAttacker)
                    );
                    nextBLoss[b][t][a] = toCoarseBucket(
                        ValorantEconomyRules.nextCredits(cred, actions[a], false, t, false)
                    );
                }
            }
        }
        boolean[] rootAffA = new boolean[k];
        boolean[] rootAffB = new boolean[k];
        for (int a = 0; a < k; a++) {
            rootAffA[a] = ValorantEconomyRules.canAfford(creditsA, actions[a]);
            rootAffB[a] = ValorantEconomyRules.canAfford(creditsB, actions[a]);
        }

        // Backward induction over joint Markov Game value V[bA][tA][bB][tB] = expected rounds won by A.
        double[][][][] prevV = new double[buckets][tiers][buckets][tiers];
        double[][][][] currV = new double[buckets][tiers][buckets][tiers];

        double[] rootMixA = new double[k];
        double[] rootMixB = new double[k];
        double rootValue = 0.0;
        double rootGap = 0.0;
        double[][] stageMatrix = new double[k][k];

        for (int r = 1; r <= rem; r++) {
            boolean isRoot = (r == rem);
            int minBA = isRoot ? bA0 : 0;
            int maxBA = isRoot ? bA0 : buckets - 1;
            int minTA = isRoot ? tA0 : 0;
            int maxTA = isRoot ? tA0 : tiers - 1;
            int minBB = isRoot ? bB0 : 0;
            int maxBB = isRoot ? bB0 : buckets - 1;
            int minTB = isRoot ? tB0 : 0;
            int maxTB = isRoot ? tB0 : tiers - 1;

            for (int bA = minBA; bA <= maxBA; bA++) {
                for (int tA = minTA; tA <= maxTA; tA++) {
                    for (int bB = minBB; bB <= maxBB; bB++) {
                        for (int tB = minTB; tB <= maxTB; tB++) {
                            boolean[] affA = isRoot ? rootAffA : affordable[bA];
                            boolean[] affB = isRoot ? rootAffB : affordable[bB];
                            for (int i = 0; i < k; i++) {
                                if (!affA[i]) {
                                    continue;
                                }
                                int nAW = isRoot
                                    ? toCoarseBucket(ValorantEconomyRules.nextCredits(creditsA, actions[i], true, tA, aAttacker))
                                    : nextAWin[bA][tA][i];
                                int nAL = isRoot
                                    ? toCoarseBucket(ValorantEconomyRules.nextCredits(creditsA, actions[i], false, tA, false))
                                    : nextALoss[bA][tA][i];
                                int ntAW = nextTierWin[tA];
                                int ntAL = nextTierLoss[tA];
                                for (int j = 0; j < k; j++) {
                                    if (!affB[j]) {
                                        continue;
                                    }
                                    int nBW = isRoot
                                        ? toCoarseBucket(ValorantEconomyRules.nextCredits(creditsB, actions[j], true, tB, !aAttacker))
                                        : nextBWin[bB][tB][j];
                                    int nBL = isRoot
                                        ? toCoarseBucket(ValorantEconomyRules.nextCredits(creditsB, actions[j], false, tB, false))
                                        : nextBLoss[bB][tB][j];
                                    double p = pWin[i][j];
                                    double vIfAWin = 1.0 + prevV[nAW][ntAW][nBL][nextTierLoss[tB]];
                                    double vIfALoss = prevV[nAL][ntAL][nBW][nextTierWin[tB]];
                                    stageMatrix[i][j] = p * vIfAWin + (1.0 - p) * vIfALoss;
                                }
                            }

                            StageEquilibrium eq = solveZeroSumMatrix(
                                stageMatrix, affA, affB,
                                isRoot ? REGRET_ITERATIONS * 4 : REGRET_ITERATIONS
                            );
                            currV[bA][tA][bB][tB] = eq.value;
                            if (isRoot) {
                                rootMixA = eq.mixA;
                                rootMixB = eq.mixB;
                                rootValue = eq.value;
                                rootGap = eq.exploitabilityGap;
                            }
                        }
                    }
                }
            }
            double[][][][] tmp = prevV;
            prevV = currV;
            currV = tmp;
        }

        Map<EconomyAction, Double> mixAMap = new EnumMap<>(EconomyAction.class);
        Map<EconomyAction, Double> mixBMap = new EnumMap<>(EconomyAction.class);
        EconomyAction bestAction = EconomyAction.ECO;
        double bestWeight = -1.0;
        for (int i = 0; i < k; i++) {
            if (rootAffA[i]) {
                mixAMap.put(actions[i], round4(rootMixA[i]));
                if (rootMixA[i] > bestWeight) {
                    bestWeight = rootMixA[i];
                    bestAction = actions[i];
                }
            }
            if (rootAffB[i]) {
                mixBMap.put(actions[i], round4(rootMixB[i]));
            }
        }

        long micros = (System.nanoTime() - startNs) / 1000L;
        return new NashRecommendation(
            bestAction,
            mixAMap,
            mixBMap,
            rootValue / rem,
            rootGap / rem,
            micros
        );
    }

    /**
     * Produces an {@link OpponentEconomyPolicy} grounded in the solved Nash opponent mix.
     */
    public OpponentEconomyPolicy asOpponentPolicy(
        int creditsA,
        int lossTierA,
        int creditsB,
        int lossTierB,
        Side sideA,
        double skillDiffLogit
    ) {
        return (remaining, ourAction) -> {
            NashRecommendation eq = solve(
                creditsA, lossTierA, creditsB, lossTierB,
                Math.min(MAX_NASH_HORIZON, remaining), sideA, skillDiffLogit
            );
            double expectedLoadout = 0.0;
            for (Map.Entry<EconomyAction, Double> entry : eq.teamBMixedStrategy().entrySet()) {
                expectedLoadout += entry.getKey().baseLoadoutFactor() * entry.getValue();
            }
            return expectedLoadout > 0.0 ? expectedLoadout : 0.45;
        };
    }

    record StageEquilibrium(double value, double[] mixA, double[] mixB, double exploitabilityGap) {
    }

    /**
     * Exact pure saddle-point fast path followed by CFR+/Regret Matching (Hart &amp; Mas-Colell 2000)
     * for non-saddle 2-player zero-sum matrix games.
     */
    static StageEquilibrium solveZeroSumMatrix(
        double[][] payoff,
        boolean[] validA,
        boolean[] validB,
        int iterations
    ) {
        int k = payoff.length;
        int[] idxA = activeIndices(validA);
        int[] idxB = activeIndices(validB);
        int m = idxA.length;
        int n = idxB.length;

        // O(m * n) pure saddle-point fast path: exact 0.0 exploitability in nanoseconds
        double maximin = Double.NEGATIVE_INFINITY;
        int saddleRow = 0;
        for (int i = 0; i < m; i++) {
            double rowMin = Double.POSITIVE_INFINITY;
            for (int j = 0; j < n; j++) {
                double cell = payoff[idxA[i]][idxB[j]];
                if (cell < rowMin) {
                    rowMin = cell;
                }
            }
            if (rowMin > maximin) {
                maximin = rowMin;
                saddleRow = i;
            }
        }
        double minimax = Double.POSITIVE_INFINITY;
        int saddleCol = 0;
        for (int j = 0; j < n; j++) {
            double colMax = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < m; i++) {
                double cell = payoff[idxA[i]][idxB[j]];
                if (cell > colMax) {
                    colMax = cell;
                }
            }
            if (colMax < minimax) {
                minimax = colMax;
                saddleCol = j;
            }
        }
        if (Math.abs(minimax - maximin) <= 1e-12) {
            double[] fullA = new double[k];
            double[] fullB = new double[k];
            fullA[idxA[saddleRow]] = 1.0;
            fullB[idxB[saddleCol]] = 1.0;
            return new StageEquilibrium(maximin, fullA, fullB, 0.0);
        }

        double[] regretA = new double[m];
        double[] regretB = new double[n];
        double[] stratA = new double[m];
        double[] stratB = new double[n];
        double[] sumA = new double[m];
        double[] sumB = new double[n];

        for (int iter = 0; iter < iterations; iter++) {
            normalisePositiveRegrets(regretA, stratA);
            normalisePositiveRegrets(regretB, stratB);

            // Compute expected payoff against opponent's current strategy
            double vCur = 0.0;
            double[] utilA = new double[m];
            double[] utilB = new double[n];
            for (int i = 0; i < m; i++) {
                double rowVal = 0.0;
                for (int j = 0; j < n; j++) {
                    double cell = payoff[idxA[i]][idxB[j]];
                    rowVal += stratB[j] * cell;
                    utilB[j] += stratA[i] * cell;
                }
                utilA[i] = rowVal;
                vCur += stratA[i] * rowVal;
            }

            // Linearly weighted averaging (CFR+ style) accelerates 1/T^2 convergence
            double weight = iter + 1.0;
            for (int i = 0; i < m; i++) {
                regretA[i] = Math.max(0.0, regretA[i] + (utilA[i] - vCur));
                sumA[i] += weight * stratA[i];
            }
            for (int j = 0; j < n; j++) {
                // Team B minimises Team A's payoff -> regret is (vCur - utilB[j])
                regretB[j] = Math.max(0.0, regretB[j] + (vCur - utilB[j]));
                sumB[j] += weight * stratB[j];
            }
        }

        double[] avgA = normalise(sumA);
        double[] avgB = normalise(sumB);

        // Compute exact Nash saddle-point value and exploitability gap:
        // gap = max_{i} (e_i^T M avgB) - min_{j} (avgA^T M e_j) >= 0.
        double bestResponseA = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < m; i++) {
            double v = 0.0;
            for (int j = 0; j < n; j++) {
                v += payoff[idxA[i]][idxB[j]] * avgB[j];
            }
            if (v > bestResponseA) {
                bestResponseA = v;
            }
        }
        double bestResponseB = Double.POSITIVE_INFINITY;
        for (int j = 0; j < n; j++) {
            double v = 0.0;
            for (int i = 0; i < m; i++) {
                v += avgA[i] * payoff[idxA[i]][idxB[j]];
            }
            if (v < bestResponseB) {
                bestResponseB = v;
            }
        }

        double eqValue = 0.5 * (bestResponseA + bestResponseB);
        double gap = Math.max(0.0, bestResponseA - bestResponseB);

        double[] fullA = new double[k];
        double[] fullB = new double[k];
        for (int i = 0; i < m; i++) {
            fullA[idxA[i]] = avgA[i];
        }
        for (int j = 0; j < n; j++) {
            fullB[idxB[j]] = avgB[j];
        }
        return new StageEquilibrium(eqValue, fullA, fullB, gap);
    }

    private static int[] activeIndices(boolean[] valid) {
        int count = 0;
        for (boolean v : valid) {
            if (v) {
                count++;
            }
        }
        if (count == 0) {
            return new int[] {0};
        }
        int[] out = new int[count];
        int p = 0;
        for (int i = 0; i < valid.length; i++) {
            if (valid[i]) {
                out[p++] = i;
            }
        }
        return out;
    }

    private static void normalisePositiveRegrets(double[] regrets, double[] out) {
        double sum = 0.0;
        for (double r : regrets) {
            if (r > 0.0) {
                sum += r;
            }
        }
        if (sum <= 1e-12) {
            double u = 1.0 / out.length;
            for (int i = 0; i < out.length; i++) {
                out[i] = u;
            }
            return;
        }
        for (int i = 0; i < out.length; i++) {
            out[i] = Math.max(0.0, regrets[i]) / sum;
        }
    }

    private static double[] normalise(double[] values) {
        double sum = 0.0;
        for (double v : values) {
            sum += v;
        }
        double[] out = new double[values.length];
        if (sum <= 1e-12) {
            double u = 1.0 / values.length;
            for (int i = 0; i < values.length; i++) {
                out[i] = u;
            }
            return out;
        }
        for (int i = 0; i < values.length; i++) {
            out[i] = values[i] / sum;
        }
        return out;
    }

    private static int toCoarseBucket(int credits) {
        int clamped = Math.max(0, Math.min(ValorantEconomyRules.CREDIT_CAP, credits));
        return clamped / COARSE_BUCKET_SIZE;
    }

    private static int bucketMidCredits(int bucket) {
        if (bucket <= 0) {
            return ValorantEconomyRules.HALF_RESET_CREDITS;
        }
        return Math.min(ValorantEconomyRules.CREDIT_CAP, bucket * COARSE_BUCKET_SIZE + 500);
    }

    private static int clampTier(int tier) {
        return Math.max(0, Math.min(ValorantEconomyRules.MAX_LOSS_TIER, tier));
    }

    private static double round4(double v) {
        return Math.round(v * 10_000.0) / 10_000.0;
    }
}
