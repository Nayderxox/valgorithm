package dev.valgorithm.engine.economy;

import dev.valgorithm.domain.EconomyAction;

/**
 * Valorant competitive economy rules and state transitions.
 */
public final class ValorantEconomyRules {

    public static final int WIN_REWARD = 3000;
    public static final int PLANT_BONUS = 300;
    public static final int CREDIT_CAP = 9000;
    public static final int HALF_RESET_CREDITS = 800;
    public static final int BUCKET_SIZE = 500;
    public static final int MAX_BUCKET = CREDIT_CAP / BUCKET_SIZE; // 18
    public static final int MAX_LOSS_TIER = 2;
    public static final int MAX_HALF_ROUNDS = 12;

    private ValorantEconomyRules() {
    }

    public static int lossReward(int lossTier) {
        return switch (Math.max(0, Math.min(MAX_LOSS_TIER, lossTier))) {
            case 0 -> 1900;
            case 1 -> 2400;
            default -> 2900;
        };
    }

    public static int nextCredits(int creditsBefore, EconomyAction action, boolean won, int lossTierBefore, boolean planted) {
        int remaining = Math.max(0, creditsBefore - action.cost());
        int income = won ? WIN_REWARD : lossReward(lossTierBefore);
        int bonus = planted ? PLANT_BONUS : 0;
        return Math.min(CREDIT_CAP, remaining + income + bonus);
    }

    /**
     * Valorant consecutive loss-bonus tier transition: a round win resets the streak back to
     * tier {@code 0} (1900 credits on the next loss), while a loss increments up to tier {@code 2} (2900).
     */
    public static int nextLossTier(int lossTierBefore, boolean won) {
        if (won) {
            return 0;
        }
        return Math.min(MAX_LOSS_TIER, lossTierBefore + 1);
    }

    public static int toBucket(int credits) {
        int clamped = Math.max(0, Math.min(CREDIT_CAP, credits));
        return clamped / BUCKET_SIZE;
    }

    public static int fromBucket(int bucket) {
        int clamped = Math.max(0, Math.min(MAX_BUCKET, bucket));
        return clamped * BUCKET_SIZE;
    }

    public static boolean canAfford(int credits, EconomyAction action) {
        return credits >= action.cost();
    }
}
