package dev.valgorithm.engine.pricing;

/**
 * Fractional Kelly criterion position sizer with minimum-edge filter and stake cap.
 */
public final class KellySizer {

    public record KellyDecision(double edge, double fullKelly, double stakeFraction, boolean shouldBet) {
    }

    private final double kellyFraction;
    private final double minEdge;
    private final double maxStakeFraction;

    public KellySizer(double kellyFraction, double minEdge, double maxStakeFraction) {
        this.kellyFraction = kellyFraction;
        this.minEdge = minEdge;
        this.maxStakeFraction = maxStakeFraction;
    }

    public KellySizer() {
        this(0.25, 0.02, 0.05);
    }

    public KellyDecision size(double modelProb, double decimalOdds) {
        double impliedProb = 1.0 / Math.max(1.01, decimalOdds);
        double edge = modelProb - impliedProb;
        if (edge < minEdge) {
            return new KellyDecision(edge, 0.0, 0.0, false);
        }
        double b = decimalOdds - 1.0;
        double fullKelly = (modelProb * b - (1.0 - modelProb)) / b;
        if (fullKelly <= 0.0) {
            return new KellyDecision(edge, 0.0, 0.0, false);
        }
        double stake = Math.min(maxStakeFraction, fullKelly * kellyFraction);
        return new KellyDecision(edge, fullKelly, stake, stake > 0.0);
    }
}
