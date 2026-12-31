package dev.valgorithm.engine.pricing;

import java.util.SplittableRandom;

/**
 * Deterministic simulated bookmaker odds model applying market lag, seeded noise,
 * and bookmaker overround (vig).
 */
public final class SimulatedOddsModel {

    public record MarketQuote(double fairProb, double impliedProbWithVig, double decimalOdds) {
    }

    private final double vig;
    private final double lagBlend;
    private final double noiseStdDev;

    public SimulatedOddsModel(double vig, double lagBlend, double noiseStdDev) {
        if (vig < 0.0 || vig >= 0.5) {
            throw new IllegalArgumentException("vig must be in [0, 0.5)");
        }
        this.vig = vig;
        this.lagBlend = lagBlend;
        this.noiseStdDev = noiseStdDev;
    }

    public SimulatedOddsModel() {
        this(0.045, 0.25, 0.025);
    }

    public MarketQuote quote(double modelProb, double laggedProb, SplittableRandom rng) {
        double raw = (1.0 - lagBlend) * modelProb + lagBlend * laggedProb;
        double noise = (rng.nextDouble() - 0.5) * 2.0 * noiseStdDev * Math.sqrt(3.0);
        double fair = clampProb(raw + noise);
        double implied = clampProb(fair * (1.0 + vig));
        double decimalOdds = 1.0 / implied;
        return new MarketQuote(fair, implied, decimalOdds);
    }

    private static double clampProb(double p) {
        return Math.max(0.05, Math.min(0.95, p));
    }
}
