package dev.valgorithm.engine.tilt;

import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Hierarchical Empirical-Bayes + Time-Decaying Hawkes Tilt Model (implements {@link TiltModel}).
 *
 * <p>Replaces flat consecutive-loss counting with continuous-time loss excitation:
 * {@code lambda_tilt(t_i) = sum_{j < i, loss_j} exp(-(t_i - t_j) / tau_decay)},
 * combined with Empirical-Bayes map win-rate shrinkage ({@code kappa = 8.0}) so back-to-back
 * losses within a 2-hour session produce sharp tilt intensity while losses separated by days decay.
 */
public final class HawkesTiltModel implements TiltModel {

    public static final double DEFAULT_DECAY_HOURS = 3.0;
    public static final double DEFAULT_MAP_SHRINKAGE_KAPPA = 8.0;

    public record HawkesFeature(
        String matchId,
        double skillDiff,
        int priorLossStreak,
        double hawkesIntensity,
        double kdDelta,
        int won
    ) {
    }

    public record MapPrior(String mapName, int games, double rawWinRate, double shrunkWinRate) {
    }

    public record HawkesCoefficients(
        double intercept,
        double skillWeight,
        double streakWeight,
        double hawkesWeight,
        double kdWeight,
        int iterations,
        boolean converged
    ) {
        public double tiltLogitAdjustment(int priorLossStreak, double hawkesIntensity) {
            // Apply half-normal tilt prior: loss streaks / acute loss bursts cannot boost skill
            double sTerm = Math.min(0.0, streakWeight) * Math.min(5, priorLossStreak);
            double hTerm = Math.min(0.0, hawkesWeight) * Math.min(5.0, hawkesIntensity);
            return Math.max(-1.2, sTerm + hTerm);
        }

        /**
         * Mean-centered tilt adjustment around the player's strictly causal running baseline
         * ({@code meanStreak}, {@code meanHawkes}) so stacking on top of a marginal skill rating
         * (Glicko-2) preserves probability calibration (zero average shift).
         */
        public double centeredTiltLogitAdjustment(
            int priorLossStreak,
            double meanStreak,
            double hawkesIntensity,
            double meanHawkes
        ) {
            double sTerm = Math.min(0.0, streakWeight) * (Math.min(5, priorLossStreak) - meanStreak);
            double hTerm = Math.min(0.0, hawkesWeight) * (Math.min(5.0, hawkesIntensity) - meanHawkes);
            return Math.max(-1.0, Math.min(0.6, sTerm + hTerm));
        }
    }

    public record HawkesTiltReport(
        TiltAnalysisEngine.TiltReport baseReport,
        double decayHours,
        double meanHawkesIntensity,
        double maxHawkesIntensity,
        HawkesCoefficients hawkesCoefficients,
        List<MapPrior> mapPriors
    ) {
        public HawkesTiltReport {
            mapPriors = mapPriors == null ? List.of() : List.copyOf(mapPriors);
        }
    }

    private static final int DIM = 5;
    private final double decayHours;
    private final double mapKappa;
    private final double l2Penalty;
    private final TiltAnalysisEngine baseEngine;

    public HawkesTiltModel(double decayHours, double mapKappa, double l2Penalty) {
        if (decayHours <= 0.0) {
            throw new IllegalArgumentException("decayHours must be positive");
        }
        this.decayHours = decayHours;
        this.mapKappa = mapKappa;
        this.l2Penalty = l2Penalty;
        this.baseEngine = new TiltAnalysisEngine();
    }

    public HawkesTiltModel() {
        this(DEFAULT_DECAY_HOURS, DEFAULT_MAP_SHRINKAGE_KAPPA, 1.5);
    }

    @Override
    public TiltAnalysisEngine.TiltReport analyse(List<MatchRecord> chronologicalMatches) {
        return baseEngine.analyse(chronologicalMatches);
    }

    public HawkesTiltReport analyseFull(List<MatchRecord> chronologicalMatches) {
        TiltAnalysisEngine.TiltReport base = baseEngine.analyse(chronologicalMatches);
        List<HawkesFeature> features = extractHawkesFeatures(chronologicalMatches);
        HawkesCoefficients coef = fitHawkesIrls(features);

        double sumIntensity = 0.0;
        double maxIntensity = 0.0;
        for (HawkesFeature f : features) {
            sumIntensity += f.hawkesIntensity();
            if (f.hawkesIntensity() > maxIntensity) {
                maxIntensity = f.hawkesIntensity();
            }
        }
        double meanIntensity = features.isEmpty() ? 0.0 : sumIntensity / features.size();
        List<MapPrior> priors = computeEmpiricalBayesMapPriors(chronologicalMatches);
        return new HawkesTiltReport(base, decayHours, meanIntensity, maxIntensity, coef, priors);
    }

    /**
     * Strictly causal extraction of exponential-decay Hawkes loss intensity at each match time t_i.
     */
    public List<HawkesFeature> extractHawkesFeatures(List<MatchRecord> chronologicalMatches) {
        List<HawkesFeature> out = new ArrayList<>();
        int priorLossStreak = 0;
        double hawkesState = 0.0;
        Instant lastMatchTime = null;
        double rollingKdSum = 0.0;
        int rollingKdCount = 0;
        double emaWinRate = 0.5;
        double decaySeconds = decayHours * 3600.0;

        for (MatchRecord match : chronologicalMatches) {
            MatchResult result = match.stats().result();
            if (result != MatchResult.WIN && result != MatchResult.LOSS) {
                continue;
            }
            Instant current = match.playedAt();
            if (lastMatchTime != null && current != null) {
                double dtSec = Math.max(0.0, Duration.between(lastMatchTime, current).toSeconds());
                hawkesState *= Math.exp(-dtSec / decaySeconds);
            }

            double baselineKd = rollingKdCount == 0 ? 1.0 : rollingKdSum / rollingKdCount;
            double skillDiff = (emaWinRate - 0.5) * 2.0;
            int won = result == MatchResult.WIN ? 1 : 0;

            out.add(new HawkesFeature(
                match.matchId(),
                skillDiff,
                priorLossStreak,
                hawkesState,
                baselineKd - 1.0,
                won
            ));

            // Causal post-match state update
            if (won == 0) {
                hawkesState += 1.0;
                priorLossStreak++;
            } else {
                // Winning partially relieves acute emotional arousal
                hawkesState *= 0.35;
                priorLossStreak = 0;
            }
            lastMatchTime = current;
            if (match.stats().kdRatio() != null) {
                rollingKdSum += match.stats().kdRatio();
                rollingKdCount++;
            }
            emaWinRate = 0.85 * emaWinRate + 0.15 * won;
        }
        return out;
    }

    public HawkesCoefficients fitHawkesIrls(List<HawkesFeature> features) {
        if (features == null || features.isEmpty()) {
            return new HawkesCoefficients(0.0, 0.0, 0.0, 0.0, 0.0, 0, true);
        }
        double[] beta = new double[DIM];
        boolean converged = false;
        int iter = 0;
        for (; iter < 80; iter++) {
            double[] grad = new double[DIM];
            double[][] hess = new double[DIM][DIM];
            for (HawkesFeature f : features) {
                double[] x = {
                    1.0,
                    f.skillDiff(),
                    Math.min(5, f.priorLossStreak()),
                    Math.min(5.0, f.hawkesIntensity()),
                    f.kdDelta()
                };
                double z = dot(beta, x);
                double p = LogisticRegressionIrls.sigmoid(z);
                double w = Math.max(1e-12, p * (1.0 - p));
                double err = p - f.won();
                for (int i = 0; i < DIM; i++) {
                    grad[i] += x[i] * err;
                    for (int j = 0; j < DIM; j++) {
                        hess[i][j] += w * x[i] * x[j];
                    }
                }
            }
            for (int i = 1; i < DIM; i++) {
                grad[i] += l2Penalty * beta[i];
                hess[i][i] += l2Penalty;
            }
            hess[0][0] += 1e-6;

            double[] step = solveSystem(hess, grad);
            double maxStep = 0.0;
            for (double s : step) {
                maxStep = Math.max(maxStep, Math.abs(s));
            }
            double damping = maxStep > 1.0 ? 1.0 / maxStep : 1.0;
            double maxDelta = 0.0;
            for (int i = 0; i < DIM; i++) {
                double d = damping * step[i];
                beta[i] -= d;
                maxDelta = Math.max(maxDelta, Math.abs(d));
            }
            if (maxDelta < 1e-7) {
                converged = true;
                iter++;
                break;
            }
        }
        return new HawkesCoefficients(beta[0], beta[1], beta[2], beta[3], beta[4], iter, converged);
    }

    public List<MapPrior> computeEmpiricalBayesMapPriors(List<MatchRecord> matches) {
        int totalGames = 0;
        int totalWins = 0;
        Map<String, int[]> mapCounts = new LinkedHashMap<>();
        for (MatchRecord m : matches) {
            MatchResult res = m.stats().result();
            if (res != MatchResult.WIN && res != MatchResult.LOSS) {
                continue;
            }
            int w = res == MatchResult.WIN ? 1 : 0;
            totalGames++;
            totalWins += w;
            String map = (m.mapName() == null || m.mapName().isBlank()) ? "UNKNOWN" : m.mapName();
            int[] c = mapCounts.computeIfAbsent(map, k -> new int[2]);
            c[0]++;
            c[1] += w;
        }
        double globalPrior = totalGames == 0 ? 0.5 : (double) totalWins / totalGames;
        List<MapPrior> priors = new ArrayList<>(mapCounts.size());
        for (Map.Entry<String, int[]> entry : mapCounts.entrySet()) {
            int n = entry.getValue()[0];
            int wins = entry.getValue()[1];
            double raw = (double) wins / n;
            double shrunk = (wins + mapKappa * globalPrior) / (n + mapKappa);
            priors.add(new MapPrior(entry.getKey(), n, raw, shrunk));
        }
        priors.sort((a, b) -> Integer.compare(b.games(), a.games()));
        return priors;
    }

    private static double dot(double[] a, double[] b) {
        double s = 0.0;
        for (int i = 0; i < a.length; i++) {
            s += a[i] * b[i];
        }
        return s;
    }

    private static double[] solveSystem(double[][] matrix, double[] rhs) {
        int n = rhs.length;
        double[][] a = new double[n][n + 1];
        for (int i = 0; i < n; i++) {
            System.arraycopy(matrix[i], 0, a[i], 0, n);
            a[i][n] = rhs[i];
        }
        for (int col = 0; col < n; col++) {
            int pivot = col;
            for (int row = col + 1; row < n; row++) {
                if (Math.abs(a[row][col]) > Math.abs(a[pivot][col])) {
                    pivot = row;
                }
            }
            double[] tmp = a[col];
            a[col] = a[pivot];
            a[pivot] = tmp;

            double diag = a[col][col];
            if (Math.abs(diag) < 1e-12) {
                diag = 1e-12;
            }
            for (int j = col; j <= n; j++) {
                a[col][j] /= diag;
            }
            for (int row = 0; row < n; row++) {
                if (row == col) {
                    continue;
                }
                double factor = a[row][col];
                for (int j = col; j <= n; j++) {
                    a[row][j] -= factor * a[col][j];
                }
            }
        }
        double[] x = new double[n];
        for (int i = 0; i < n; i++) {
            x[i] = a[i][n];
        }
        return x;
    }
}
