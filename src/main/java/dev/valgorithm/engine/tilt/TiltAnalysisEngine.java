package dev.valgorithm.engine.tilt;

import dev.valgorithm.domain.MatchRecord;
import java.util.ArrayList;
import java.util.List;

/**
 * Computes streak buckets (0, 1, 2, 3, 4+) with Wilson 95% confidence intervals,
 * two-sided proportion z-test, and L2-regularised IRLS logistic regression coefficients.
 */
public final class TiltAnalysisEngine implements TiltModel {

    private static final double Z_95 = 1.959963984540054;
    private static final List<String> BUCKET_LABELS = List.of("0", "1", "2", "3", "4+");

    public record StreakBucket(
        String label,
        int games,
        int wins,
        double winRate,
        double ciLower,
        double ciUpper
    ) {
    }

    public record ZTestResult(double zStatistic, double pValue, boolean significantAt005) {
    }

    public record TiltReport(
        List<StreakBucket> buckets,
        ZTestResult coldVsTiltedTest,
        LogisticRegressionIrls.Coefficients coefficients
    ) {
        public TiltReport {
            buckets = buckets == null ? List.of() : List.copyOf(buckets);
        }
    }

    private final LogisticRegressionIrls irls;

    public TiltAnalysisEngine(LogisticRegressionIrls irls) {
        this.irls = irls;
    }

    public TiltAnalysisEngine() {
        this(new LogisticRegressionIrls());
    }

    @Override
    public TiltReport analyse(List<MatchRecord> chronologicalMatches) {
        List<TiltFeatureExtractor.MatchFeature> features = TiltFeatureExtractor.extract(chronologicalMatches);
        int[] games = new int[5];
        int[] wins = new int[5];

        int coldGames = 0;
        int coldWins = 0;
        int tiltedGames = 0;
        int tiltedWins = 0;

        for (TiltFeatureExtractor.MatchFeature f : features) {
            int idx = Math.min(4, f.priorLossStreak());
            games[idx]++;
            wins[idx] += f.won();
            if (f.priorLossStreak() == 0) {
                coldGames++;
                coldWins += f.won();
            } else if (f.priorLossStreak() >= 2) {
                tiltedGames++;
                tiltedWins += f.won();
            }
        }

        List<StreakBucket> buckets = new ArrayList<>(5);
        for (int i = 0; i < 5; i++) {
            double[] ci = wilsonInterval95(wins[i], games[i]);
            double rate = games[i] == 0 ? 0.0 : (double) wins[i] / games[i];
            buckets.add(new StreakBucket(BUCKET_LABELS.get(i), games[i], wins[i], rate, ci[0], ci[1]));
        }

        ZTestResult zTest = twoSidedProportionZTest(coldWins, coldGames, tiltedWins, tiltedGames);
        LogisticRegressionIrls.Coefficients coef = irls.fit(features);
        return new TiltReport(buckets, zTest, coef);
    }

    public static double[] wilsonInterval95(int wins, int games) {
        if (games <= 0) {
            return new double[] {0.0, 0.0};
        }
        double p = (double) wins / games;
        double z2 = Z_95 * Z_95;
        double denom = 1.0 + z2 / games;
        double center = (p + z2 / (2.0 * games)) / denom;
        double halfWidth = (Z_95 * Math.sqrt((p * (1.0 - p) + z2 / (4.0 * games)) / games)) / denom;
        return new double[] {
            Math.max(0.0, center - halfWidth),
            Math.min(1.0, center + halfWidth)
        };
    }

    public static ZTestResult twoSidedProportionZTest(int wins1, int n1, int wins2, int n2) {
        if (n1 <= 0 || n2 <= 0) {
            return new ZTestResult(0.0, 1.0, false);
        }
        double p1 = (double) wins1 / n1;
        double p2 = (double) wins2 / n2;
        double pooled = (double) (wins1 + wins2) / (n1 + n2);
        double se = Math.sqrt(pooled * (1.0 - pooled) * (1.0 / n1 + 1.0 / n2));
        if (se < 1e-12) {
            return new ZTestResult(0.0, 1.0, false);
        }
        double z = (p1 - p2) / se;
        double pValue = 2.0 * (1.0 - normalCdf(Math.abs(z)));
        return new ZTestResult(z, pValue, pValue < 0.05);
    }

    /**
     * Abramowitz & Stegun 7.1.26 approximation for standard normal CDF.
     */
    private static double normalCdf(double x) {
        double t = 1.0 / (1.0 + 0.2316419 * Math.abs(x));
        double d = 0.3989422804014327 * Math.exp(-x * x / 2.0);
        double poly = t * (0.319381530
            + t * (-0.356563782
            + t * (1.781477937
            + t * (-1.821255978
            + t * 1.330274429))));
        double cdf = 1.0 - d * poly;
        return x >= 0.0 ? cdf : 1.0 - cdf;
    }
}
