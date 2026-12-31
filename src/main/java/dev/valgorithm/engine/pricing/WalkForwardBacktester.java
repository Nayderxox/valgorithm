package dev.valgorithm.engine.pricing;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.engine.markov.MatchMarkovEngine;
import dev.valgorithm.engine.rating.EloRatingEngine;
import dev.valgorithm.engine.rating.Glicko2RatingEngine;
import dev.valgorithm.engine.tilt.LogisticRegressionIrls;
import dev.valgorithm.engine.tilt.TiltFeatureExtractor;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Strictly chronological walk-forward backtester comparing:
 * {@code RAW_ELO}, {@code GLICKO2_MARKOV_TILT}, and {@code MARKET_IMPLIED}.
 *
 * <p>Guarantees zero lookahead: predictions for match {@code t} only depend on state
 * updated strictly from matches {@code 0 .. t-1}.
 */
public final class WalkForwardBacktester {

    public enum Strategy {
        RAW_ELO,
        GLICKO2_MARKOV_TILT,
        MARKET_IMPLIED
    }

    public record BetRecord(
        String matchId,
        double predictedProb,
        double marketImpliedProb,
        double edge,
        double stakeFraction,
        int outcome,
        double pnl,
        double bankrollAfter
    ) {
    }

    public record BacktestResult(
        Strategy strategy,
        long seed,
        int totalMatches,
        int betsPlaced,
        CalibrationMetrics.CalibrationReport calibration,
        double startingBankroll,
        double endingBankroll,
        double roi,
        List<Double> predictions,
        List<BetRecord> bets
    ) {
        public BacktestResult {
            predictions = predictions == null ? List.of() : List.copyOf(predictions);
            bets = bets == null ? List.of() : List.copyOf(bets);
        }
    }

    private final EloRatingEngine eloEngine;
    private final Glicko2RatingEngine glickoEngine;
    private final MatchMarkovEngine matchMarkov;
    private final SimulatedOddsModel oddsModel;
    private final KellySizer kellySizer;
    private final LogisticRegressionIrls tiltIrls;

    public WalkForwardBacktester(
        EloRatingEngine eloEngine,
        Glicko2RatingEngine glickoEngine,
        MatchMarkovEngine matchMarkov,
        SimulatedOddsModel oddsModel,
        KellySizer kellySizer
    ) {
        this.eloEngine = eloEngine;
        this.glickoEngine = glickoEngine;
        this.matchMarkov = matchMarkov;
        this.oddsModel = oddsModel;
        this.kellySizer = kellySizer;
        this.tiltIrls = new LogisticRegressionIrls(2.0, 50, 1e-6);
    }

    public WalkForwardBacktester() {
        this(
            new EloRatingEngine(28.0, true),
            new Glicko2RatingEngine(0.5),
            new MatchMarkovEngine(),
            new SimulatedOddsModel(),
            new KellySizer(0.25, 0.02, 0.05)
        );
    }

    public BacktestResult run(
        List<MatchRecord> chronologicalMatches,
        Strategy strategy,
        long seed,
        double startingBankroll
    ) {
        SplittableRandom rng = new SplittableRandom(seed);
        double elo = 1500.0;
        double prevElo = 1500.0;
        Glicko2RatingEngine.RatingState glicko = new Glicko2RatingEngine.RatingState(1500.0, 200.0, 0.06);
        int priorLossStreak = 0;
        double rollingKdSum = 0.0;
        int rollingKdCount = 0;
        double emaWinRate = 0.5;
        List<TiltFeatureExtractor.MatchFeature> pastFeatures = new ArrayList<>();

        double bankroll = startingBankroll;
        List<Double> preds = new ArrayList<>();
        List<Integer> outcomes = new ArrayList<>();
        List<BetRecord> bets = new ArrayList<>();

        for (MatchRecord match : chronologicalMatches) {
            MatchResult res = match.stats().result();
            if (res != MatchResult.WIN && res != MatchResult.LOSS) {
                continue;
            }
            int won = res == MatchResult.WIN ? 1 : 0;

            double rawEloProb = eloEngine.expectedScore(elo, 1500.0);
            double laggedEloProb = eloEngine.expectedScore(prevElo, 1500.0);
            double glickoBase = glickoEngine.expectedScore(glicko, 1500.0, 120.0);

            // Causal online IRLS tilt estimation strictly from prior matches 0 .. t-1.
            double causalStreakLogitWeight = 0.0;
            if (pastFeatures.size() >= 20) {
                LogisticRegressionIrls.Coefficients coef = tiltIrls.fit(pastFeatures);
                if (coef.converged()) {
                    // Half-normal prior: tilt cannot magically boost win odds; clamp to [-0.45, 0.0].
                    double shrink = Math.min(1.0, pastFeatures.size() / 60.0);
                    causalStreakLogitWeight = shrink * Math.max(-0.45, Math.min(0.0, coef.streakWeight()));
                }
            }

            // Properly invert Glicko-2 match win probability -> per-round win probability for actual format,
            // then apply the causal tilt adjustment cleanly in match-calibrated log-odds space.
            MatchMarkovEngine.Format format = resolveFormat(match);
            double baseRoundProb = matchMarkov.invertMatchProbToRoundProb(format, glickoBase);
            double tiltMatchLogit = logit(glickoBase) + causalStreakLogitWeight * Math.min(4, priorLossStreak);
            double tiltTargetMatch = sigmoid(tiltMatchLogit);
            double tiltRoundProb = clampProb(
                priorLossStreak == 0
                    ? baseRoundProb
                    : matchMarkov.invertMatchProbToRoundProb(format, tiltTargetMatch)
            );
            double glickoMarkovProb = matchMarkov.matchWinProbability(
                format, 0, 0, tiltRoundProb, tiltRoundProb, true
            );

            SimulatedOddsModel.MarketQuote quote = oddsModel.quote(glickoBase, laggedEloProb, rng);
            double pred = switch (strategy) {
                case RAW_ELO -> rawEloProb;
                case GLICKO2_MARKOV_TILT -> glickoMarkovProb;
                case MARKET_IMPLIED -> quote.fairProb();
            };

            preds.add(pred);
            outcomes.add(won);

            KellySizer.KellyDecision decision = kellySizer.size(pred, quote.decimalOdds());
            if (decision.shouldBet() && strategy != Strategy.MARKET_IMPLIED) {
                double stake = bankroll * decision.stakeFraction();
                double pnl = won == 1 ? stake * (quote.decimalOdds() - 1.0) : -stake;
                bankroll += pnl;
                bets.add(new BetRecord(
                    match.matchId(),
                    pred,
                    quote.impliedProbWithVig(),
                    decision.edge(),
                    decision.stakeFraction(),
                    won,
                    pnl,
                    bankroll
                ));
            }

            // Strictly causal state update AFTER prediction & wagering at time t
            double baselineKd = rollingKdCount == 0 ? 1.0 : rollingKdSum / rollingKdCount;
            pastFeatures.add(new TiltFeatureExtractor.MatchFeature(
                match.matchId(),
                (emaWinRate - 0.5) * 2.0,
                priorLossStreak,
                baselineKd - 1.0,
                won
            ));

            prevElo = elo;
            int margin = (match.roundsFor() != null && match.roundsAgainst() != null)
                ? Math.abs(match.roundsFor() - match.roundsAgainst())
                : 0;
            elo = eloEngine.updateRating(elo, 1500.0, won, margin);
            glicko = glickoEngine.update(
                glicko,
                List.of(new Glicko2RatingEngine.OpponentResult(1500.0, 120.0, won))
            );
            priorLossStreak = won == 1 ? 0 : priorLossStreak + 1;
            if (match.stats().kdRatio() != null) {
                rollingKdSum += match.stats().kdRatio();
                rollingKdCount++;
            }
            emaWinRate = 0.85 * emaWinRate + 0.15 * won;
        }

        CalibrationMetrics.CalibrationReport cal = preds.isEmpty()
            ? new CalibrationMetrics.CalibrationReport(0.0, 0.0, 0.0, 0.0)
            : CalibrationMetrics.evaluate(preds, outcomes);
        double roi = startingBankroll <= 0.0 ? 0.0 : (bankroll - startingBankroll) / startingBankroll;

        return new BacktestResult(
            strategy, seed, preds.size(), bets.size(), cal, startingBankroll, bankroll, roi, preds, bets
        );
    }

    private static MatchMarkovEngine.Format resolveFormat(MatchRecord match) {
        if (match.game() == GameTitle.R6_SIEGE) {
            return MatchMarkovEngine.Format.R6_RANKED;
        }
        if (match.mode() == MatchMode.SWIFTPLAY) {
            return MatchMarkovEngine.Format.VALORANT_SWIFTPLAY;
        }
        return MatchMarkovEngine.Format.VALORANT_COMP;
    }

    private static double logit(double p) {
        double c = clampProb(p);
        return Math.log(c / (1.0 - c));
    }

    private static double sigmoid(double z) {
        if (z >= 0.0) {
            double e = Math.exp(-z);
            return 1.0 / (1.0 + e);
        }
        double e = Math.exp(z);
        return e / (1.0 + e);
    }

    private static double clampProb(double p) {
        return Math.max(0.02, Math.min(0.98, p));
    }
}
