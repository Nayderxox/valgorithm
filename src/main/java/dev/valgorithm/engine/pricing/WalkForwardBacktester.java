package dev.valgorithm.engine.pricing;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.engine.markov.MatchMarkovEngine;
import dev.valgorithm.engine.rating.EloRatingEngine;
import dev.valgorithm.engine.rating.Glicko2RatingEngine;
import dev.valgorithm.engine.tilt.HawkesTiltModel;
import dev.valgorithm.engine.tilt.LogisticRegressionIrls;
import dev.valgorithm.engine.tilt.TiltFeatureExtractor;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;

/**
 * Strictly chronological walk-forward backtester comparing:
 * {@code RAW_ELO}, {@code GLICKO2_MARKOV_TILT}, {@code GLICKO2_HAWKES_TILT},
 * and {@code MARKET_IMPLIED}.
 *
 * <p>Guarantees zero lookahead: predictions for match {@code t} only depend on state
 * updated strictly from matches {@code 0 .. t-1}. Reports Brier, BSS, Log-Loss, 10-bin ECE,
 * reliability bins, ROI, per-bet Sharpe ratio, max drawdown, and equity curve.
 */
public final class WalkForwardBacktester {

    public enum Strategy {
        RAW_ELO,
        GLICKO2_MARKOV_TILT,
        GLICKO2_HAWKES_TILT,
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
        double sharpeRatio,
        double maxDrawdown,
        List<Double> equityCurve,
        List<Double> predictions,
        List<BetRecord> bets
    ) {
        public BacktestResult {
            equityCurve = equityCurve == null ? List.of() : List.copyOf(equityCurve);
            predictions = predictions == null ? List.of() : List.copyOf(predictions);
            bets = bets == null ? List.of() : List.copyOf(bets);
        }
    }

    private final EloRatingEngine eloEngine;
    private final EloRatingEngine publicBookElo;
    private final Glicko2RatingEngine glickoEngine;
    private final MatchMarkovEngine matchMarkov;
    private final SimulatedOddsModel oddsModel;
    private final KellySizer kellySizer;
    private final LogisticRegressionIrls tiltIrls;
    private final HawkesTiltModel hawkesModel;

    public WalkForwardBacktester(
        EloRatingEngine eloEngine,
        Glicko2RatingEngine glickoEngine,
        MatchMarkovEngine matchMarkov,
        SimulatedOddsModel oddsModel,
        KellySizer kellySizer
    ) {
        this.eloEngine = eloEngine;
        this.publicBookElo = new EloRatingEngine(18.0, false);
        this.glickoEngine = glickoEngine;
        this.matchMarkov = matchMarkov;
        this.oddsModel = oddsModel;
        this.kellySizer = kellySizer;
        this.tiltIrls = new LogisticRegressionIrls(2.0, 50, 1e-6);
        this.hawkesModel = new HawkesTiltModel(3.0, 8.0, 2.0);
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
        double publicElo = 1500.0;
        double prevPublicElo = 1500.0;
        Glicko2RatingEngine.RatingState glicko = new Glicko2RatingEngine.RatingState(1500.0, 200.0, 0.06);
        int priorLossStreak = 0;
        double hawkesState = 0.0;
        Instant lastMatchTime = null;
        double decaySeconds = HawkesTiltModel.DEFAULT_DECAY_HOURS * 3600.0;

        double rollingKdSum = 0.0;
        int rollingKdCount = 0;
        double streakSum = 0.0;
        double hawkesSum = 0.0;
        double emaWinRate = 0.5;
        int totalDecided = 0;
        int totalWins = 0;
        Map<String, int[]> mapCounts = new HashMap<>();

        List<TiltFeatureExtractor.MatchFeature> pastFeatures = new ArrayList<>();
        List<HawkesTiltModel.HawkesFeature> pastHawkes = new ArrayList<>();

        double bankroll = startingBankroll;
        double peakBankroll = startingBankroll;
        double maxDrawdown = 0.0;
        List<Double> equityCurve = new ArrayList<>();
        equityCurve.add(startingBankroll);

        List<Double> preds = new ArrayList<>();
        List<Integer> outcomes = new ArrayList<>();
        List<BetRecord> bets = new ArrayList<>();
        List<Double> betReturns = new ArrayList<>();

        for (MatchRecord match : chronologicalMatches) {
            MatchResult res = match.stats().result();
            if (res != MatchResult.WIN && res != MatchResult.LOSS) {
                continue;
            }
            int won = res == MatchResult.WIN ? 1 : 0;

            Instant current = match.playedAt();
            if (lastMatchTime != null && current != null) {
                double dtSec = Math.max(0.0, Duration.between(lastMatchTime, current).toSeconds());
                hawkesState *= Math.exp(-dtSec / decaySeconds);
            }

            double rawEloProb = eloEngine.expectedScore(elo, 1500.0);
            double pubNowProb = publicBookElo.expectedScore(publicElo, 1500.0);
            double pubLagProb = publicBookElo.expectedScore(prevPublicElo, 1500.0);
            double glickoBase = glickoEngine.expectedScore(glicko, 1500.0, 120.0);
            MatchMarkovEngine.Format format = resolveFormat(match);
            double sideAsym = format == MatchMarkovEngine.Format.R6_RANKED ? 0.14 : 0.08;
            double roundScale = format == MatchMarkovEngine.Format.VALORANT_COMP ? 3.8 : 2.1;
            double causalMeanStreak = totalDecided == 0 ? 0.0 : streakSum / totalDecided;
            double causalMeanHawkes = totalDecided == 0 ? 0.0 : hawkesSum / totalDecided;

            // Causal streak IRLS (mean-centered) propagated through side-asymmetric Match Markov chain
            double causalStreakWeight = 0.0;
            if (strategy == Strategy.GLICKO2_MARKOV_TILT && pastFeatures.size() >= 20) {
                LogisticRegressionIrls.Coefficients coef = tiltIrls.fit(pastFeatures);
                if (coef.converged()) {
                    double shrink = Math.min(1.0, pastFeatures.size() / 60.0);
                    causalStreakWeight = shrink * Math.max(-0.45, Math.min(0.0, coef.streakWeight()));
                }
            }

            double glickoMarkovProb = glickoBase;
            if (strategy == Strategy.GLICKO2_MARKOV_TILT) {
                double pRoundBase = clampProb(matchMarkov.invertMatchProbToRoundProb(format, glickoBase));
                double centeredStreak = Math.min(4, priorLossStreak) - causalMeanStreak;
                double roundShift = (causalStreakWeight * centeredStreak) / roundScale;
                double pRoundAtk = clampProb(sigmoid(logit(pRoundBase) + roundShift - sideAsym));
                double pRoundDef = clampProb(sigmoid(logit(pRoundBase) + roundShift + sideAsym));
                glickoMarkovProb = matchMarkov.matchWinProbability(format, 0, 0, pRoundAtk, pRoundDef, true);
            }

            // Causal mean-centered Hawkes + Empirical-Bayes map shrinkage propagated through Match Markov chain
            double glickoHawkesProb = glickoBase;
            if (strategy == Strategy.GLICKO2_HAWKES_TILT) {
                double tiltShift = 0.0;
                if (pastHawkes.size() >= 24) {
                    HawkesTiltModel.HawkesCoefficients hCoef = hawkesModel.fitHawkesIrls(pastHawkes);
                    if (hCoef.converged()) {
                        double shrink = Math.min(1.0, pastHawkes.size() / 60.0);
                        tiltShift = shrink * hCoef.centeredTiltLogitAdjustment(
                            priorLossStreak, causalMeanStreak, hawkesState, causalMeanHawkes
                        );
                    }
                }
                double mapShift = causalMapLogitShift(match.mapName(), mapCounts, totalDecided, totalWins);
                double pRoundBase = clampProb(matchMarkov.invertMatchProbToRoundProb(format, glickoBase));
                double roundShift = (tiltShift + mapShift) / roundScale;
                double pRoundAtk = clampProb(sigmoid(logit(pRoundBase) + roundShift - sideAsym));
                double pRoundDef = clampProb(sigmoid(logit(pRoundBase) + roundShift + sideAsym));
                glickoHawkesProb = matchMarkov.matchWinProbability(format, 0, 0, pRoundAtk, pRoundDef, true);
            }

            // Simulated bookmaker quotes from lagged public consensus Elo (unaware of RD, Hawkes tilt, or map priors)
            SimulatedOddsModel.MarketQuote quote = oddsModel.quote(pubNowProb, pubLagProb, rng);
            double pred = switch (strategy) {
                case RAW_ELO -> rawEloProb;
                case GLICKO2_MARKOV_TILT -> glickoMarkovProb;
                case GLICKO2_HAWKES_TILT -> glickoHawkesProb;
                case MARKET_IMPLIED -> quote.fairProb();
            };

            preds.add(pred);
            outcomes.add(won);

            KellySizer.KellyDecision decision = kellySizer.size(pred, quote.decimalOdds());
            if (decision.shouldBet() && strategy != Strategy.MARKET_IMPLIED) {
                double before = bankroll;
                double stake = bankroll * decision.stakeFraction();
                double pnl = won == 1 ? stake * (quote.decimalOdds() - 1.0) : -stake;
                bankroll += pnl;
                if (before > 1e-9) {
                    betReturns.add(pnl / before);
                }
                if (bankroll > peakBankroll) {
                    peakBankroll = bankroll;
                }
                if (peakBankroll > 1e-9) {
                    double dd = (peakBankroll - bankroll) / peakBankroll;
                    if (dd > maxDrawdown) {
                        maxDrawdown = dd;
                    }
                }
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
            equityCurve.add(bankroll);

            // Strictly causal state update AFTER prediction & wagering at time t
            double baselineKd = rollingKdCount == 0 ? 1.0 : rollingKdSum / rollingKdCount;
            double skillProxy = (emaWinRate - 0.5) * 2.0;
            pastFeatures.add(new TiltFeatureExtractor.MatchFeature(
                match.matchId(), skillProxy, priorLossStreak, baselineKd - 1.0, won
            ));
            pastHawkes.add(new HawkesTiltModel.HawkesFeature(
                match.matchId(), skillProxy, priorLossStreak, hawkesState, baselineKd - 1.0, won
            ));
            streakSum += Math.min(4, priorLossStreak);
            hawkesSum += Math.min(5.0, hawkesState);

            prevPublicElo = publicElo;
            publicElo = publicBookElo.updateRating(publicElo, 1500.0, won, 0);
            int margin = (match.roundsFor() != null && match.roundsAgainst() != null)
                ? Math.abs(match.roundsFor() - match.roundsAgainst())
                : 0;
            elo = eloEngine.updateRating(elo, 1500.0, won, margin);
            glicko = glickoEngine.update(
                glicko,
                List.of(new Glicko2RatingEngine.OpponentResult(1500.0, 120.0, won))
            );
            if (won == 1) {
                priorLossStreak = 0;
                hawkesState *= 0.35;
            } else {
                priorLossStreak++;
                hawkesState += 1.0;
            }
            lastMatchTime = current;
            if (match.stats().kdRatio() != null) {
                rollingKdSum += match.stats().kdRatio();
                rollingKdCount++;
            }
            emaWinRate = 0.85 * emaWinRate + 0.15 * won;
            totalDecided++;
            totalWins += won;
            String mapKey = (match.mapName() == null || match.mapName().isBlank()) ? "UNKNOWN" : match.mapName();
            int[] mc = mapCounts.computeIfAbsent(mapKey, k -> new int[2]);
            mc[0]++;
            mc[1] += won;
        }

        CalibrationMetrics.CalibrationReport cal = preds.isEmpty()
            ? new CalibrationMetrics.CalibrationReport(0.0, 0.0, 0.0, 0.0)
            : CalibrationMetrics.evaluate(preds, outcomes);
        double roi = startingBankroll <= 0.0 ? 0.0 : (bankroll - startingBankroll) / startingBankroll;
        double sharpe = computeSharpe(betReturns);

        return new BacktestResult(
            strategy, seed, preds.size(), bets.size(), cal, startingBankroll, bankroll, roi,
            sharpe, maxDrawdown, equityCurve, preds, bets
        );
    }

    private static double causalMapLogitShift(
        String mapName,
        Map<String, int[]> mapCounts,
        int totalDecided,
        int totalWins
    ) {
        if (totalDecided < 15 || mapName == null || mapName.isBlank()) {
            return 0.0;
        }
        int[] c = mapCounts.get(mapName);
        if (c == null || c[0] < 3) {
            return 0.0;
        }
        double globalRate = (double) totalWins / totalDecided;
        double kappa = HawkesTiltModel.DEFAULT_MAP_SHRINKAGE_KAPPA;
        double shrunkMapRate = (c[1] + kappa * globalRate) / (c[0] + kappa);
        double shift = logit(shrunkMapRate) - logit(globalRate);
        return Math.max(-0.35, Math.min(0.35, 0.40 * shift));
    }

    private static double computeSharpe(List<Double> returns) {
        if (returns.size() < 2) {
            return 0.0;
        }
        double sum = 0.0;
        for (double r : returns) {
            sum += r;
        }
        double mean = sum / returns.size();
        double varSum = 0.0;
        for (double r : returns) {
            double d = r - mean;
            varSum += d * d;
        }
        double std = Math.sqrt(varSum / (returns.size() - 1));
        if (std <= 1e-12) {
            return 0.0;
        }
        // True per-bet Sharpe ratio (mean / std), avoiding N-inflated t-statistic reporting
        return mean / std;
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
