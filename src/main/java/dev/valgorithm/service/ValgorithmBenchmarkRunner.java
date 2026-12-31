package dev.valgorithm.service;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.Side;
import dev.valgorithm.engine.economy.EconomyDpOptimiser;
import dev.valgorithm.engine.economy.NashEconomySolver;
import dev.valgorithm.engine.pricing.WalkForwardBacktester;
import dev.valgorithm.engine.tilt.HawkesTiltModel;
import dev.valgorithm.ingestion.SyntheticMatchGenerator;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Reproducible benchmark CLI runner triggered by {@code --valgorithm.bench=true}.
 * Evaluates bundled real match histories (392 matches) + 500-match seeded Valorant/R6 walk-forward
 * backtests + 4D Economy DP &amp; 2-player Nash Equilibrium latency, prints a Markdown summary, and exits.
 */
@Component
@ConditionalOnProperty(name = "valgorithm.bench", havingValue = "true")
public class ValgorithmBenchmarkRunner implements ApplicationRunner {

    private final ValgorithmService service;
    private final ConfigurableApplicationContext context;

    public ValgorithmBenchmarkRunner(ValgorithmService service, ConfigurableApplicationContext context) {
        this.service = service;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        System.out.println("=== VALGORITHM v1.0.0 REPRODUCIBLE BENCHMARK ===");
        List<ValgorithmService.IngestResult> realIngest = service.ingestBundledRealSamples();
        for (ValgorithmService.IngestResult r : realIngest) {
            System.out.printf(Locale.ROOT, "Real Dataset [%s / %s]: %d matches ingested, %d rating snapshots%n",
                r.handle(), r.game(), r.ingestedMatches(), r.ratingSnapshotsSaved());
            HawkesTiltModel.HawkesTiltReport h = service.analyseHawkesTilt(r.handle());
            System.out.printf(Locale.ROOT,
                "  Hawkes Tilt (tau=%.1fh): meanLambda=%.3f, streakW=%.4f, hawkesW=%.4f, coldVsTilted p=%.4f, maps=%d%n",
                h.decayHours(), h.meanHawkesIntensity(),
                h.hawkesCoefficients().streakWeight(), h.hawkesCoefficients().hawkesWeight(),
                h.baseReport().coldVsTiltedTest().pValue(), h.mapPriors().size());
        }

        WalkForwardBacktester backtester = new WalkForwardBacktester();
        Instant start = Instant.parse("2026-01-01T00:00:00Z");
        List<MatchRecord> synthVal = SyntheticMatchGenerator.generate(
            "BenchVal500", GameTitle.VALORANT, 500, 20261231L, 0.24, start
        );
        System.out.println("\n--- 500-Match Valorant Competitive Walk-Forward Backtest (Seed 20261231) ---");
        System.out.println("| Strategy | Bets | Brier | BSS | Log-Loss | ECE (10-bin) | ROI | Sharpe | MaxDD |");
        System.out.println("| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |");
        for (WalkForwardBacktester.Strategy st : WalkForwardBacktester.Strategy.values()) {
            WalkForwardBacktester.BacktestResult res = backtester.run(synthVal, st, 99L, 1000.0);
            System.out.printf(Locale.ROOT,
                "| %s | %d | %.4f | %.4f | %.4f | %.4f | %+.2f%% | %.2f | %.2f%% |%n",
                st.name(), res.betsPlaced(),
                res.calibration().brierScore(), res.calibration().brierSkillScore(),
                res.calibration().logLoss(), res.calibration().ece10Bin(),
                res.roi() * 100.0, res.sharpeRatio(), res.maxDrawdown() * 100.0
            );
        }

        // Real R6 267-match walk-forward backtest
        List<WalkForwardBacktester.BacktestResult> realR6Bt =
            service.runBacktest("RealR6History", GameTitle.R6_SIEGE, 99L, 1000.0);
        System.out.println("\n--- Real R6 Ranked History Walk-Forward Backtest (267 rows) ---");
        for (WalkForwardBacktester.BacktestResult res : realR6Bt) {
            System.out.printf(Locale.ROOT,
                "  %-22s matches=%d bets=%d brier=%.4f ece=%.4f roi=%+.2f%% maxDD=%.2f%%%n",
                res.strategy().name(), res.totalMatches(), res.betsPlaced(),
                res.calibration().brierScore(), res.calibration().ece10Bin(),
                res.roi() * 100.0, res.maxDrawdown() * 100.0
            );
        }

        EconomyDpOptimiser dp = new EconomyDpOptimiser();
        // Warmup JIT
        dp.recommend(4500, 0, 4, 4, 12, Side.ATTACK, 0.0);
        EconomyDpOptimiser.EconomyRecommendation dpRec = dp.recommend(3200, 1, 6, 5, 12, Side.ATTACK, 0.05);
        NashEconomySolver nash = new NashEconomySolver();
        nash.solve(3000, 1, 4000, 0, 6, Side.ATTACK, 0.0);
        NashEconomySolver.NashRecommendation nashRec = nash.solve(3000, 1, 4000, 0, 6, Side.ATTACK, 0.0);
        System.out.printf(Locale.ROOT,
            "%nEconomy 4D Bellman DP (12-round): best=%s, matchWinProb=%.4f, latency=%d us%n",
            dpRec.bestAction(), dpRec.expectedValue(), dpRec.computeMicros());
        System.out.printf(Locale.ROOT,
            "Economy 2P Nash Markov Game (6-round): primary=%s, eqRate=%.4f, exploitability=%.5f, latency=%d us, mixA=%s%n",
            nashRec.primaryAction(), nashRec.equilibriumWinRate(), nashRec.exploitabilityGap(),
            nashRec.computeMicros(), nashRec.teamAMixedStrategy());

        SpringApplication.exit(context, () -> 0);
    }
}
