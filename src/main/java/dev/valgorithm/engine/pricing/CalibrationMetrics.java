package dev.valgorithm.engine.pricing;

import java.util.ArrayList;
import java.util.List;

/**
 * Proper scoring rules and calibration metrics: Brier score, Brier Skill Score,
 * Log-Loss, 10-bin Expected Calibration Error (ECE), and per-bin reliability curve points.
 */
public final class CalibrationMetrics {

    public record ReliabilityBin(
        double binCenter,
        double avgPredicted,
        double empiricalRate,
        int count
    ) {
    }

    public record CalibrationReport(
        double brierScore,
        double brierSkillScore,
        double logLoss,
        double ece10Bin,
        List<ReliabilityBin> reliabilityBins
    ) {
        public CalibrationReport {
            reliabilityBins = reliabilityBins == null ? List.of() : List.copyOf(reliabilityBins);
        }

        public CalibrationReport(double brierScore, double brierSkillScore, double logLoss, double ece10Bin) {
            this(brierScore, brierSkillScore, logLoss, ece10Bin, List.of());
        }
    }

    private CalibrationMetrics() {
    }

    public static CalibrationReport evaluate(List<Double> probs, List<Integer> outcomes) {
        if (probs.size() != outcomes.size() || probs.isEmpty()) {
            throw new IllegalArgumentException("probs and outcomes must be non-empty and equal length");
        }
        int n = probs.size();
        double brierSum = 0.0;
        double logLossSum = 0.0;
        double outcomeSum = 0.0;

        int[] binCount = new int[10];
        double[] binProbSum = new double[10];
        double[] binOutSum = new double[10];

        for (int i = 0; i < n; i++) {
            double p = Math.max(1e-6, Math.min(1.0 - 1e-6, probs.get(i)));
            int y = outcomes.get(i);
            double diff = p - y;
            brierSum += diff * diff;
            logLossSum += -(y * Math.log(p) + (1 - y) * Math.log(1.0 - p));
            outcomeSum += y;

            int bin = Math.min(9, (int) Math.floor(p * 10.0));
            binCount[bin]++;
            binProbSum[bin] += p;
            binOutSum[bin] += y;
        }

        double brier = brierSum / n;
        double baseRate = outcomeSum / n;
        double climatologyBrier = baseRate * (1.0 - baseRate);
        double bss = climatologyBrier <= 1e-12 ? 0.0 : 1.0 - (brier / climatologyBrier);

        double ece = 0.0;
        List<ReliabilityBin> bins = new ArrayList<>(10);
        for (int b = 0; b < 10; b++) {
            double center = (b + 0.5) / 10.0;
            if (binCount[b] == 0) {
                bins.add(new ReliabilityBin(center, center, 0.0, 0));
                continue;
            }
            double avgProb = binProbSum[b] / binCount[b];
            double avgOut = binOutSum[b] / binCount[b];
            ece += ((double) binCount[b] / n) * Math.abs(avgProb - avgOut);
            bins.add(new ReliabilityBin(center, avgProb, avgOut, binCount[b]));
        }

        return new CalibrationReport(brier, bss, logLossSum / n, ece, bins);
    }
}
