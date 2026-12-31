package dev.valgorithm.engine.rating;

/**
 * Elo rating engine with optional logarithmic margin-of-victory (MOV) scaling.
 */
public final class EloRatingEngine {

    private final double kFactor;
    private final boolean marginOfVictoryEnabled;

    public EloRatingEngine(double kFactor, boolean marginOfVictoryEnabled) {
        if (kFactor <= 0.0) {
            throw new IllegalArgumentException("kFactor must be positive");
        }
        this.kFactor = kFactor;
        this.marginOfVictoryEnabled = marginOfVictoryEnabled;
    }

    public double expectedScore(double ratingA, double ratingB) {
        return 1.0 / (1.0 + Math.pow(10.0, (ratingB - ratingA) / 400.0));
    }

    public double updateRating(double ratingA, double ratingB, double scoreA, int roundMargin) {
        double expected = expectedScore(ratingA, ratingB);
        double movMultiplier = 1.0;
        if (marginOfVictoryEnabled && roundMargin > 0) {
            double winnerMinusLoser = scoreA >= 0.5 ? (ratingA - ratingB) : (ratingB - ratingA);
            double denom = Math.max(0.5, (winnerMinusLoser * 0.001) + 2.2);
            movMultiplier = Math.log(roundMargin + 1.0) * (2.2 / denom);
        }
        return ratingA + kFactor * movMultiplier * (scoreA - expected);
    }

    public double kFactor() {
        return kFactor;
    }
}
