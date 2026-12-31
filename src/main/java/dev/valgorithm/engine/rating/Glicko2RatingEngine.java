package dev.valgorithm.engine.rating;

import java.util.List;

/**
 * Exact Mark Glickman (2012) Glicko-2 rating engine with Illinois volatility iteration.
 *
 * <p>Reference: "Example of the Glicko-2 system", Mark E. Glickman (March 22, 2022).
 */
public final class Glicko2RatingEngine {

    public static final double SCALE = 173.7178;
    public static final double DEFAULT_RATING = 1500.0;
    public static final double DEFAULT_RD = 350.0;
    public static final double DEFAULT_VOLATILITY = 0.06;
    public static final double DEFAULT_TAU = 0.5;
    private static final double CONVERGENCE_EPSILON = 1e-6;
    private static final int MAX_ITERATIONS = 100;

    public record RatingState(double rating, double rd, double volatility) {
        public static RatingState defaultState() {
            return new RatingState(DEFAULT_RATING, DEFAULT_RD, DEFAULT_VOLATILITY);
        }
    }

    public record OpponentResult(double rating, double rd, double score) {
    }

    private final double tau;

    public Glicko2RatingEngine(double tau) {
        if (tau <= 0.0) {
            throw new IllegalArgumentException("tau must be positive");
        }
        this.tau = tau;
    }

    public Glicko2RatingEngine() {
        this(DEFAULT_TAU);
    }

    public double expectedScore(RatingState player, double opponentRating, double opponentRd) {
        double mu = (player.rating() - DEFAULT_RATING) / SCALE;
        double muJ = (opponentRating - DEFAULT_RATING) / SCALE;
        double phiJ = opponentRd / SCALE;
        return eFunc(mu, muJ, phiJ);
    }

    public RatingState update(RatingState player, List<OpponentResult> results) {
        double mu = (player.rating() - DEFAULT_RATING) / SCALE;
        double phi = player.rd() / SCALE;
        double sigma = player.volatility();

        if (results == null || results.isEmpty()) {
            double phiStar = Math.sqrt(phi * phi + sigma * sigma);
            return new RatingState(player.rating(), phiStar * SCALE, sigma);
        }

        double vInv = 0.0;
        double deltaSum = 0.0;
        for (OpponentResult opp : results) {
            double muJ = (opp.rating() - DEFAULT_RATING) / SCALE;
            double phiJ = opp.rd() / SCALE;
            double gJ = gFunc(phiJ);
            double eJ = eFunc(mu, muJ, phiJ);
            vInv += gJ * gJ * eJ * (1.0 - eJ);
            deltaSum += gJ * (opp.score() - eJ);
        }
        double v = 1.0 / vInv;
        double delta = v * deltaSum;

        double newSigma = computeNewVolatility(phi, sigma, v, delta);
        double phiStar = Math.sqrt(phi * phi + newSigma * newSigma);
        double phiPrime = 1.0 / Math.sqrt(1.0 / (phiStar * phiStar) + 1.0 / v);
        double muPrime = mu + phiPrime * phiPrime * deltaSum;

        return new RatingState(
            muPrime * SCALE + DEFAULT_RATING,
            phiPrime * SCALE,
            newSigma
        );
    }

    private double computeNewVolatility(double phi, double sigma, double v, double delta) {
        double a = Math.log(sigma * sigma);
        double bigA = a;
        double bigB;
        double deltaSq = delta * delta;
        double phiSq = phi * phi;

        if (deltaSq > phiSq + v) {
            bigB = Math.log(deltaSq - phiSq - v);
        } else {
            int k = 1;
            while (f(a - k * tau, deltaSq, phiSq, v, a) < 0.0 && k < MAX_ITERATIONS) {
                k++;
            }
            bigB = a - k * tau;
        }

        double fA = f(bigA, deltaSq, phiSq, v, a);
        double fB = f(bigB, deltaSq, phiSq, v, a);

        int iter = 0;
        while (Math.abs(bigB - bigA) > CONVERGENCE_EPSILON && iter < MAX_ITERATIONS) {
            double bigC = bigA + (bigA - bigB) * fA / (fB - fA);
            double fC = f(bigC, deltaSq, phiSq, v, a);
            if (fC * fB <= 0.0) {
                bigA = bigB;
                fA = fB;
            } else {
                fA /= 2.0;
            }
            bigB = bigC;
            fB = fC;
            iter++;
        }
        return Math.exp(bigA / 2.0);
    }

    private double f(double x, double deltaSq, double phiSq, double v, double a) {
        double expX = Math.exp(x);
        double denom = phiSq + v + expX;
        double term1 = expX * (deltaSq - phiSq - v - expX) / (2.0 * denom * denom);
        double term2 = (x - a) / (tau * tau);
        return term1 - term2;
    }

    private static double gFunc(double phi) {
        return 1.0 / Math.sqrt(1.0 + (3.0 * phi * phi) / (Math.PI * Math.PI));
    }

    private static double eFunc(double mu, double muJ, double phiJ) {
        return 1.0 / (1.0 + Math.exp(-gFunc(phiJ) * (mu - muJ)));
    }
}
