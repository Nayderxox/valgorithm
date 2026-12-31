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

        // dp[r][b][t] = expected value (in match-win units) with r rounds left in half
        int buckets = ValorantEconomyRules.MAX_BUCKET + 1;
        int tiers = ValorantEconomyRules.MAX_LOSS_TIER + 1;
        double[][][] dp = new double[rem + 1][buckets][tiers];

        // Terminal value at end of half (r = 0)
        for (int b = 0; b < buckets; b++) {
            for (int t = 0; t < tiers; t++) {
                // Anchor to match win probability at half break (or current score shifted by half progress).
                double terminal = matchMarkov.matchWinProbability(
                    MatchMarkovEngine.Format.VALORANT_COMP,
                    Math.min(12, scoreA),
                    Math.min(12, scoreB),
                    baseRoundA,
                    baseRoundD,
                    sideA == Side.ATTACK
                );
                // Small carry-over reward for avoiding broke transitions mid-match
                dp[0][b][t] = terminal;
            }
        }

        // Backward induction over remaining rounds in half
        for (int r = 1; r <= rem; r++) {
            boolean mustBuyBest = isMustBuy(r, scoreA, scoreB);
            for (int b = 0; b < buckets; b++) {
                int cred = ValorantEconomyRules.fromBucket(b);
                for (int t = 0; t < tiers; t++) {
                    List<EconomyAction> candidates = feasibleActions(cred, mustBuyBest);
                    double bestEv = Double.NEGATIVE_INFINITY;
                    for (EconomyAction action : candidates) {
                        double ev = actionValue(dp, r, cred, t, action, sideA, skillDiffLogit, rem);
                        if (ev > bestEv) {
                            bestEv = ev;
                        }
                    }
                    dp[r][b][t] = bestEv;
                }
            }
        }

        boolean mustBuyNow = isMustBuy(rem, scoreA, scoreB);
        int startCredits = ValorantEconomyRules.fromBucket(bucket);
        List<EconomyAction> actions = feasibleActions(startCredits, mustBuyNow);
        Map<EconomyAction, Double> evs = new EnumMap<>(EconomyAction.class);
        EconomyAction bestAction = actions.get(0);
        double bestEv = Double.NEGATIVE_INFINITY;

        for (EconomyAction action : actions) {
            double ev = actionValue(dp, rem, startCredits, tier, action, sideA, skillDiffLogit, rem);
            evs.put(action, ev);
            if (ev > bestEv) {
                bestEv = ev;
                bestAction = action;
            }
        }

        long micros = (System.nanoTime() - startNs) / 1000L;
        return new EconomyRecommendation(bestAction, bestEv, evs, micros);
    }

    private double actionValue(
        double[][][] dp,
        int r,
        int credits,
        int lossTier,
        EconomyAction action,
        Side sideA,
        double skillDiffLogit,
        int totalHorizon
    ) {
        double oppLoadout = opponentPolicy.expectedOpponentLoadout(r, action);
        double pWin = roundMarkov.roundWinProbability(
            5, 5, false, skillDiffLogit, sideA, action.baseLoadoutFactor(), oppLoadout, 0.0
        );
        int nextCredWin = ValorantEconomyRules.nextCredits(credits, action, true, lossTier, sideA == Side.ATTACK);
        int nextCredLoss = ValorantEconomyRules.nextCredits(credits, action, false, lossTier, false);
        int nextTierWin = ValorantEconomyRules.nextLossTier(lossTier, true);
        int nextTierLoss = ValorantEconomyRules.nextLossTier(lossTier, false);

        double immediateWeight = 1.0 / (totalHorizon + 4.0);
        double contWin = dp[r - 1][ValorantEconomyRules.toBucket(nextCredWin)][nextTierWin];
        double contLoss = dp[r - 1][ValorantEconomyRules.toBucket(nextCredLoss)][nextTierLoss];
        return pWin * (immediateWeight + contWin) + (1.0 - pWin) * contLoss;
    }

    private static boolean isMustBuy(int remainingRoundsInHalf, int scoreA, int scoreB) {
        return remainingRoundsInHalf == 1 || scoreA >= 12 || scoreB >= 12;
    }

    private static List<EconomyAction> feasibleActions(int credits, boolean mustBuyBest) {
        List<EconomyAction> affordable = new ArrayList<>(5);
        for (EconomyAction action : EconomyAction.values()) {
            if (ValorantEconomyRules.canAfford(credits, action)) {
                affordable.add(action);
            }
        }
        if (affordable.isEmpty()) {
            return List.of(EconomyAction.ECO);
        }
        if (mustBuyBest) {
            List<EconomyAction> nonEco = new ArrayList<>();
            for (EconomyAction action : affordable) {
                if (action != EconomyAction.ECO) {
                    nonEco.add(action);
                }
            }
            if (!nonEco.isEmpty()) {
                return nonEco;
            }
        }
        return affordable;
    }
}
