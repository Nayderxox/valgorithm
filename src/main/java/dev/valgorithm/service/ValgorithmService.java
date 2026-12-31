package dev.valgorithm.service;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.RatingSnapshotRecord;
import dev.valgorithm.domain.Side;
import dev.valgorithm.engine.economy.EconomyDpOptimiser;
import dev.valgorithm.engine.economy.NashEconomySolver;
import dev.valgorithm.engine.markov.MatchMarkovEngine;
import dev.valgorithm.engine.markov.RoundMarkovEngine;
import dev.valgorithm.engine.pricing.WalkForwardBacktester;
import dev.valgorithm.engine.rating.EloRatingEngine;
import dev.valgorithm.engine.rating.Glicko2RatingEngine;
import dev.valgorithm.engine.tilt.HawkesTiltModel;
import dev.valgorithm.engine.tilt.TiltAnalysisEngine;
import dev.valgorithm.ingestion.R6TrackerCsvParser;
import dev.valgorithm.ingestion.SyntheticMatchGenerator;
import dev.valgorithm.ingestion.ValorantTrackerCsvParser;
import dev.valgorithm.persistence.ValgorithmRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class ValgorithmService {

    public record IngestResult(String handle, String game, int ingestedMatches, int ratingSnapshotsSaved) {
    }

    public record LivePricingResult(
        double roundWinProb,
        double matchWinProb,
        double fairDecimalOdds,
        double overtimeWinProb
    ) {
    }

    private static final Instant DEFAULT_ANCHOR = Instant.parse("2026-12-31T18:00:00Z");

    private final ValgorithmRepository repository;
    private final EloRatingEngine eloEngine = new EloRatingEngine(28.0, true);
    private final Glicko2RatingEngine glickoEngine = new Glicko2RatingEngine(0.5);
    private final RoundMarkovEngine roundMarkov = new RoundMarkovEngine();
    private final MatchMarkovEngine matchMarkov = new MatchMarkovEngine();
    private final TiltAnalysisEngine tiltEngine = new TiltAnalysisEngine();
    private final HawkesTiltModel hawkesTiltModel = new HawkesTiltModel();
    private final EconomyDpOptimiser economyOptimiser = new EconomyDpOptimiser();
    private final NashEconomySolver nashSolver = new NashEconomySolver();
    private final WalkForwardBacktester backtester = new WalkForwardBacktester();

    public ValgorithmService(ValgorithmRepository repository) {
        this.repository = repository;
    }

    public IngestResult ingestCsv(String handle, GameTitle game, String csvContent) {
        List<MatchRecord> matches = game == GameTitle.R6_SIEGE
            ? new R6TrackerCsvParser(csvContent, DEFAULT_ANCHOR).load(handle)
            : new ValorantTrackerCsvParser(csvContent, DEFAULT_ANCHOR).load(handle);
        return persistAndRate(handle, game, matches);
    }

    public IngestResult ingestSeed(String handle, GameTitle game, int matchCount, long seed, double tiltPenalty) {
        Instant start = DEFAULT_ANCHOR.minusSeconds(matchCount * 2700L);
        List<MatchRecord> matches = SyntheticMatchGenerator.generate(
            handle, game, matchCount, seed, tiltPenalty, start
        );
        return persistAndRate(handle, game, matches);
    }

    public List<RatingSnapshotRecord> getRatings(String handle) {
        return repository.findRatingSnapshots(handle);
    }

    public LivePricingResult priceLive(
        MatchMarkovEngine.Format format,
        int scoreA,
        int scoreB,
        int aliveA,
        int aliveB,
        boolean objectivePlanted,
        Side sideA,
        double skillDiffLogit,
        double loadoutA,
        double loadoutB,
        double tiltLogitPenaltyA
    ) {
        double pRound = roundMarkov.roundWinProbability(
            aliveA, aliveB, objectivePlanted, skillDiffLogit, sideA, loadoutA, loadoutB, tiltLogitPenaltyA
        );
        double pAttack = roundMarkov.roundWinProbability(
            5, 5, false, skillDiffLogit, Side.ATTACK, 0.50, 0.50, tiltLogitPenaltyA
        );
        double pDefense = roundMarkov.roundWinProbability(
            5, 5, false, skillDiffLogit, Side.DEFENSE, 0.50, 0.50, tiltLogitPenaltyA
        );
        double pOt = matchMarkov.overtimeWinProbability(pAttack, pDefense);
        boolean startsOnAttack = matchMarkov.inferStartsOnAttack(
            format, scoreA, scoreB, sideA == Side.ATTACK
        );
        double pMatch;
        if (matchMarkov.isMatchOver(format, scoreA, scoreB)) {
            pMatch = matchMarkov.matchWinProbability(format, scoreA, scoreB, pAttack, pDefense, startsOnAttack);
        } else {
            double pWinRoundMatch = matchMarkov.matchWinProbability(
                format, scoreA + 1, scoreB, pAttack, pDefense, startsOnAttack
            );
            double pLoseRoundMatch = matchMarkov.matchWinProbability(
                format, scoreA, scoreB + 1, pAttack, pDefense, startsOnAttack
            );
            pMatch = pRound * pWinRoundMatch + (1.0 - pRound) * pLoseRoundMatch;
        }
        double fairOdds = pMatch <= 1e-6 ? 999.0 : 1.0 / pMatch;
        return new LivePricingResult(pRound, pMatch, fairOdds, pOt);
    }

    public EconomyDpOptimiser.EconomyRecommendation recommendEconomy(
        int credits,
        int lossTier,
        int scoreA,
        int scoreB,
        int remainingRoundsInHalf,
        Side sideA,
        double skillDiffLogit
    ) {
        return economyOptimiser.recommend(
            credits, lossTier, scoreA, scoreB, remainingRoundsInHalf, sideA, skillDiffLogit
        );
    }

    public NashEconomySolver.NashRecommendation solveNashEconomy(
        int creditsA,
        int lossTierA,
        int creditsB,
        int lossTierB,
        int remainingRoundsInHalf,
        Side sideA,
        double skillDiffLogit
    ) {
        return nashSolver.solve(
            creditsA, lossTierA, creditsB, lossTierB, remainingRoundsInHalf, sideA, skillDiffLogit
        );
    }

    public TiltAnalysisEngine.TiltReport analyseTilt(String handle) {
        return analyseTilt(handle, null);
    }

    public TiltAnalysisEngine.TiltReport analyseTilt(String handle, GameTitle game) {
        List<MatchRecord> matches = game == null
            ? repository.findMatchesForPlayer(handle)
            : repository.findMatchesForPlayer(handle, game);
        if (matches.isEmpty()) {
            throw new IllegalArgumentException("No matches found for player: " + handle);
        }
        return tiltEngine.analyse(matches);
    }

    public HawkesTiltModel.HawkesTiltReport analyseHawkesTilt(String handle) {
        return analyseHawkesTilt(handle, null);
    }

    public HawkesTiltModel.HawkesTiltReport analyseHawkesTilt(String handle, GameTitle game) {
        List<MatchRecord> matches = game == null
            ? repository.findMatchesForPlayer(handle)
            : repository.findMatchesForPlayer(handle, game);
        if (matches.isEmpty()) {
            throw new IllegalArgumentException("No matches found for player: " + handle);
        }
        return hawkesTiltModel.analyseFull(matches);
    }

    public List<IngestResult> ingestBundledRealSamples() {
        String r6Csv = readClasspathResource("samples/r6_ranked_267.csv");
        String valCsv = readClasspathResource("samples/valorant_swiftplay_125.csv");
        IngestResult r6 = ingestCsv("RealR6History", GameTitle.R6_SIEGE, r6Csv);
        IngestResult val = ingestCsv("RealValHistory", GameTitle.VALORANT, valCsv);
        return List.of(r6, val);
    }

    private static String readClasspathResource(String path) {
        ClassPathResource res = new ClassPathResource(path);
        try (InputStream in = res.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("Failed to load bundled sample dataset: " + path, ex);
        }
    }

    public List<WalkForwardBacktester.BacktestResult> runBacktest(
        String handle,
        GameTitle game,
        long seed,
        double startingBankroll
    ) {
        List<MatchRecord> matches = repository.findMatchesForPlayer(handle, game);
        if (matches.isEmpty()) {
            matches = SyntheticMatchGenerator.generate(
                handle, game, 160, seed, 0.22, DEFAULT_ANCHOR.minusSeconds(160 * 2700L)
            );
            persistAndRate(handle, game, matches);
        }

        List<WalkForwardBacktester.BacktestResult> results = new ArrayList<>(3);
        for (WalkForwardBacktester.Strategy strategy : WalkForwardBacktester.Strategy.values()) {
            WalkForwardBacktester.BacktestResult result = backtester.run(
                matches, strategy, seed, startingBankroll
            );
            String runId = UUID.randomUUID().toString();
            ValgorithmRepository.BacktestRunRow runRow = new ValgorithmRepository.BacktestRunRow(
                runId,
                strategy.name(),
                game.name(),
                seed,
                result.totalMatches(),
                result.betsPlaced(),
                result.calibration().brierScore(),
                result.calibration().brierSkillScore(),
                result.calibration().logLoss(),
                result.calibration().ece10Bin(),
                result.startingBankroll(),
                result.endingBankroll(),
                result.roi(),
                Instant.now().toString()
            );
            List<ValgorithmRepository.BacktestBetRow> betRows = result.bets().stream()
                .map(b -> new ValgorithmRepository.BacktestBetRow(
                    runId, b.matchId(), b.predictedProb(), b.marketImpliedProb(),
                    b.edge(), b.stakeFraction(), b.outcome(), b.pnl(), b.bankrollAfter()
                ))
                .toList();
            repository.saveBacktestRun(runRow, betRows);
            results.add(result);
        }
        return results;
    }

    public int countMatches() {
        return repository.countMatches();
    }

    public int countPlayers() {
        return repository.countPlayers();
    }

    private IngestResult persistAndRate(String handle, GameTitle game, List<MatchRecord> matches) {
        int saved = repository.saveMatches(matches);
        List<MatchRecord> chronological = repository.findMatchesForPlayer(handle, game);
        List<RatingSnapshotRecord> snapshots = computeSnapshots(handle, chronological);
        repository.saveRatingSnapshots(snapshots);
        return new IngestResult(handle, game.name(), saved, snapshots.size());
    }

    private List<RatingSnapshotRecord> computeSnapshots(String handle, List<MatchRecord> matches) {
        double elo = 1500.0;
        Glicko2RatingEngine.RatingState glicko = new Glicko2RatingEngine.RatingState(1500.0, 200.0, 0.06);
        int priorLossStreak = 0;
        List<RatingSnapshotRecord> snapshots = new ArrayList<>(matches.size() * 2);

        for (MatchRecord match : matches) {
            MatchResult res = match.stats().result();
            if (res != MatchResult.WIN && res != MatchResult.LOSS) {
                continue;
            }
            int won = res == MatchResult.WIN ? 1 : 0;
            int margin = (match.roundsFor() != null && match.roundsAgainst() != null)
                ? Math.abs(match.roundsFor() - match.roundsAgainst())
                : 0;
            elo = eloEngine.updateRating(elo, 1500.0, won, margin);
            glicko = glickoEngine.update(
                glicko,
                List.of(new Glicko2RatingEngine.OpponentResult(1500.0, 120.0, won))
            );
            snapshots.add(new RatingSnapshotRecord(
                handle, match.matchId(), "ELO", elo, null, null, priorLossStreak, match.playedAt()
            ));
            snapshots.add(new RatingSnapshotRecord(
                handle, match.matchId(), "GLICKO2", glicko.rating(), glicko.rd(),
                glicko.volatility(), priorLossStreak, match.playedAt()
            ));
            priorLossStreak = won == 1 ? 0 : priorLossStreak + 1;
        }
        return snapshots;
    }
}
