package dev.valgorithm.engine.economy;

import dev.valgorithm.domain.EconomyAction;
import dev.valgorithm.domain.Side;
import dev.valgorithm.engine.markov.MatchMarkovEngine;
import dev.valgorithm.engine.markov.RoundMarkovEngine;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Compressed half-horizon Bellman dynamic programming optimiser over:
 * {@code (creditBucket in 0..18, lossTier in 0..2, remainingRoundsInHalf in 1..12)}.
 *
 * <p>Terminal values at the end of the half are evaluated through {@link MatchMarkovEngine}
 * so buy decisions directly maximise match win probability rather than greedy single-round win rate.
 */
public final class EconomyDpOptimiser {

    public record EconomyRecommendation(
        EconomyAction bestAction,
        double expectedValue,
        Map<EconomyAction, Double> actionEvs,
        long computeMicros
    ) {
        public EconomyRecommendation {
            actionEvs = actionEvs == null ? Map.of() : Map.copyOf(actionEvs);
        }
    }

    private final RoundMarkovEngine roundMarkov;
    private final MatchMarkovEngine matchMarkov;
    private final OpponentEconomyPolicy opponentPolicy;

    public EconomyDpOptimiser(
        RoundMarkovEngine roundMarkov,
        MatchMarkovEngine matchMarkov,
        OpponentEconomyPolicy opponentPolicy
    ) {
        this.roundMarkov = roundMarkov;
        this.matchMarkov = matchMarkov;
        this.opponentPolicy = opponentPolicy;
    }

    public EconomyDpOptimiser() {
        this(
            new RoundMarkovEngine(),
            new MatchMarkovEngine(),
            (remaining, ourAction) -> remaining == 1
                ? EconomyAction.FULL_BUY.baseLoadoutFactor()
                : 0.45
        );
    }

    public EconomyRecommendation recommend(
        int credits,
        int lossTier,
        int scoreA,
        int scoreB,
        int remainingRoundsInHalf,
        Side sideA,
        double skillDiffLogit
    ) {
        long startNs = System.nanoTime();
        int rem = Math.max(1, Math.min(ValorantEconomyRules.MAX_HALF_ROUNDS, remainingRoundsInHalf));
        int tier = Math.max(0, Math.min(ValorantEconomyRules.MAX_LOSS_TIER, lossTier));
        int bucket = ValorantEconomyRules.toBucket(credits);

        double baseRoundA = roundMarkov.roundWinProbability(
            5, 5, false, skillDiffLogit, Side.ATTACK, 0.50, 0.50, 0.0
        );
        double baseRoundD = roundMarkov.roundWinProbability(
            5, 5, false, skillDiffLogit, Side.DEFENSE, 0.50, 0.50, 0.0
        );

        // Exact 4D half-horizon Bellman DP tracking score evolution:
        // dp[r][w][b][t] = true match win probability in [0, 1] with r rounds left in half,
        // w rounds already won in this horizon (so score is (scoreA + w, scoreB + (rem - r - w))),
        // credit bucket b, and loss-bonus tier t.
        int buckets = ValorantEconomyRules.MAX_BUCKET + 1;
        int tiers = ValorantEconomyRules.MAX_LOSS_TIER + 1;
        boolean startsOnAttack = matchMarkov.inferStartsOnAttack(
            MatchMarkovEngine.Format.VALORANT_COMP, scoreA, scoreB, sideA == Side.ATTACK
        );
        double[][][][] dp = new double[rem + 1][rem + 1][buckets][tiers];

        // Terminal value at end of half (r = 0): exact MatchMarkovEngine continuation probability.
        for (int w = 0; w <= rem; w++) {
            int endA = scoreA + w;
            int endB = scoreB + (rem - w);
            double terminal = matchMarkov.matchWinProbability(
                MatchMarkovEngine.Format.VALORANT_COMP,
                endA,
                endB,
                baseRoundA,
                baseRoundD,
                startsOnAttack
            );
            for (int b = 0; b < buckets; b++) {
                for (int t = 0; t < tiers; t++) {
                    dp[0][w][b][t] = terminal;
                }
            }
        }

        // Precompute pWin[r][actionOrdinal] once (at most 12 * 5 = 60 calls instead of ~20,000).
        EconomyAction[] allActions = EconomyAction.values();
        double[][] pWinTable = new double[rem + 1][allActions.length];
        for (int r = 1; r <= rem; r++) {
            for (int aIdx = 0; aIdx < allActions.length; aIdx++) {
                EconomyAction action = allActions[aIdx];
                double oppLoadout = opponentPolicy.expectedOpponentLoadout(r, action);
                pWinTable[r][aIdx] = roundMarkov.roundWinProbability(
                    5, 5, false, skillDiffLogit, sideA, action.baseLoadoutFactor(), oppLoadout, 0.0
                );
            }
        }

        // Precompute next-bucket and next-tier transitions per (bucket, tier, action)
        int[][][] nextBucketWin = new int[buckets][tiers][allActions.length];
        int[][][] nextBucketLoss = new int[buckets][tiers][allActions.length];
        int[][] nextTierWinTbl = new int[tiers][1];
        int[][] nextTierLossTbl = new int[tiers][1];
        boolean attacker = sideA == Side.ATTACK;
        for (int t = 0; t < tiers; t++) {
            nextTierWinTbl[t][0] = ValorantEconomyRules.nextLossTier(t, true);
            nextTierLossTbl[t][0] = ValorantEconomyRules.nextLossTier(t, false);
            for (int b = 0; b < buckets; b++) {
                int cred = ValorantEconomyRules.fromBucket(b);
                for (int aIdx = 0; aIdx < allActions.length; aIdx++) {
                    EconomyAction action = allActions[aIdx];
                    nextBucketWin[b][t][aIdx] = ValorantEconomyRules.toBucket(
                        ValorantEconomyRules.nextCredits(cred, action, true, t, attacker)
                    );
                    nextBucketLoss[b][t][aIdx] = ValorantEconomyRules.toBucket(
                        ValorantEconomyRules.nextCredits(cred, action, false, t, false)
                    );
                }
            }
        }

        // Backward induction over remaining rounds in half
        for (int r = 1; r <= rem; r++) {
            int playedInHorizon = rem - r;
            for (int w = 0; w <= playedInHorizon; w++) {
                int curA = scoreA + w;
                int curB = scoreB + (playedInHorizon - w);
                if (matchMarkov.isMatchOver(MatchMarkovEngine.Format.VALORANT_COMP, curA, curB)) {
                    double doneVal = curA > curB ? 1.0 : 0.0;
                    for (int b = 0; b < buckets; b++) {
                        for (int t = 0; t < tiers; t++) {
                            dp[r][w][b][t] = doneVal;
                        }
                    }
                    continue;
                }
                for (int b = 0; b < buckets; b++) {
                    int cred = ValorantEconomyRules.fromBucket(b);
                    for (int t = 0; t < tiers; t++) {
                        double bestEv = Double.NEGATIVE_INFINITY;
                        int ntWin = nextTierWinTbl[t][0];
                        int ntLoss = nextTierLossTbl[t][0];
                        for (int aIdx = 0; aIdx < allActions.length; aIdx++) {
                            if (!ValorantEconomyRules.canAfford(cred, allActions[aIdx])) {
                                continue;
                            }
                            double pWin = pWinTable[r][aIdx];
                            double contWin = dp[r - 1][w + 1][nextBucketWin[b][t][aIdx]][ntWin];
                            double contLoss = dp[r - 1][w][nextBucketLoss[b][t][aIdx]][ntLoss];
                            double ev = pWin * contWin + (1.0 - pWin) * contLoss;
                            if (ev > bestEv) {
                                bestEv = ev;
                            }
                        }
                        dp[r][w][b][t] = bestEv;
                    }
                }
            }
        }

        int startCredits = ValorantEconomyRules.fromBucket(bucket);
        List<EconomyAction> actions = feasibleActions(startCredits);
        Map<EconomyAction, Double> evs = new EnumMap<>(EconomyAction.class);
        EconomyAction bestAction = actions.get(0);
        double bestEv = Double.NEGATIVE_INFINITY;
        int ntWin = nextTierWinTbl[tier][0];
        int ntLoss = nextTierLossTbl[tier][0];

        for (EconomyAction action : actions) {
            int aIdx = action.ordinal();
            double pWin = pWinTable[rem][aIdx];
            double contWin = dp[rem - 1][1][nextBucketWin[bucket][tier][aIdx]][ntWin];
            double contLoss = dp[rem - 1][0][nextBucketLoss[bucket][tier][aIdx]][ntLoss];
            double ev = pWin * contWin + (1.0 - pWin) * contLoss;
            evs.put(action, ev);
            if (ev > bestEv) {
                bestEv = ev;
                bestAction = action;
            }
        }

        long micros = (System.nanoTime() - startNs) / 1000L;
        return new EconomyRecommendation(bestAction, bestEv, evs, micros);
    }

    private static List<EconomyAction> feasibleActions(int credits) {
        List<EconomyAction> affordable = new ArrayList<>(5);
        for (EconomyAction action : EconomyAction.values()) {
            if (ValorantEconomyRules.canAfford(credits, action)) {
                affordable.add(action);
            }
        }
        if (affordable.isEmpty()) {
            return List.of(EconomyAction.ECO);
        }
        return affordable;
    }
}
