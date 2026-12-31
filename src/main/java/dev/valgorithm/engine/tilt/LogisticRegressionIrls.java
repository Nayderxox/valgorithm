package dev.valgorithm.engine.tilt;

import java.util.List;

/**
 * Pure Java L2-regularised Newton-Raphson IRLS logistic regression fitting:
 * {@code logit(p) = b0 + b_skill * dMu + b_streak * lossStreak + b_kd * kdDelta}.
 */
public final class LogisticRegressionIrls {

    public record Coefficients(
        double intercept,
        double skillWeight,
        double streakWeight,
        double kdWeight,
        int iterations,
        boolean converged
    ) {
        public double predictProb(double dMu, int lossStreak, double kdDelta) {
            double z = intercept + skillWeight * dMu + streakWeight * lossStreak + kdWeight * kdDelta;
            return sigmoid(z);
        }
    }

    private static final int DIM = 4;
    private final double l2Penalty;
    private final int maxIterations;
    private final double tolerance;

    public LogisticRegressionIrls(double l2Penalty, int maxIterations, double tolerance) {
        this.l2Penalty = l2Penalty;
        this.maxIterations = maxIterations;
        this.tolerance = tolerance;
    }

    public LogisticRegressionIrls() {
        this(1.0, 100, 1e-7);
    }

    public Coefficients fit(List<TiltFeatureExtractor.MatchFeature> features) {
        if (features == null || features.isEmpty()) {
            return new Coefficients(0.0, 0.0, 0.0, 0.0, 0, true);
        }

        double[] beta = new double[DIM];
        boolean converged = false;
        int iter = 0;

        for (; iter < maxIterations; iter++) {
            double[] grad = new double[DIM];
            double[][] hess = new double[DIM][DIM];

            for (TiltFeatureExtractor.MatchFeature f : features) {
                double streak = Math.min(5, f.priorLossStreak());
                double[] x = {1.0, f.skillDiff(), streak, f.kdDelta()};
                double z = dot(beta, x);
                double p = sigmoid(z);
                double w = Math.max(1e-12, p * (1.0 - p));
                double err = p - f.won();

                for (int i = 0; i < DIM; i++) {
                    grad[i] += x[i] * err;
                    for (int j = 0; j < DIM; j++) {
                        hess[i][j] += w * x[i] * x[j];
                    }
                }
            }

            // Do not penalise intercept (index 0).
            for (int i = 1; i < DIM; i++) {
                grad[i] += l2Penalty * beta[i];
                hess[i][i] += l2Penalty;
            }
            // Tiny ridge jitter for strict positive definiteness.
            hess[0][0] += 1e-6;

            double[] step = solveLinearSystem(hess, grad);
            double maxStep = 0.0;
            for (int i = 0; i < DIM; i++) {
                maxStep = Math.max(maxStep, Math.abs(step[i]));
            }
            double damping = maxStep > 1.0 ? 1.0 / maxStep : 1.0;
            double maxDelta = 0.0;
            for (int i = 0; i < DIM; i++) {
                double delta = damping * step[i];
                beta[i] -= delta;
                maxDelta = Math.max(maxDelta, Math.abs(delta));
            }
            if (maxDelta < tolerance) {
                converged = true;
                iter++;
                break;
            }
        }
        return new Coefficients(beta[0], beta[1], beta[2], beta[3], iter, converged);
    }

    private static double[] solveLinearSystem(double[][] matrix, double[] rhs) {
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

    private static double dot(double[] a, double[] b) {
        double sum = 0.0;
        for (int i = 0; i < a.length; i++) {
            sum += a[i] * b[i];
        }
        return sum;
    }

    static double sigmoid(double z) {
        if (z >= 0.0) {
            double e = Math.exp(-z);
            return 1.0 / (1.0 + e);
        }
        double e = Math.exp(z);
        return e / (1.0 + e);
    }
}
