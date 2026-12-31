package dev.valgorithm.api;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.RatingSnapshotRecord;
import dev.valgorithm.engine.economy.EconomyDpOptimiser;
import dev.valgorithm.engine.economy.NashEconomySolver;
import dev.valgorithm.engine.pricing.WalkForwardBacktester;
import dev.valgorithm.engine.tilt.HawkesTiltModel;
import dev.valgorithm.engine.tilt.TiltAnalysisEngine;
import dev.valgorithm.service.ValgorithmService;
import jakarta.validation.Valid;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
public class ValgorithmController {

    private final ValgorithmService service;

    public ValgorithmController(ValgorithmService service) {
        this.service = service;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return Map.of(
            "status", "UP",
            "service", "valgorithm",
            "matches", service.countMatches(),
            "players", service.countPlayers()
        );
    }

    @PostMapping("/ingest/csv")
    public ValgorithmService.IngestResult ingestCsv(@Valid @RequestBody ApiDtos.CsvIngestRequest req) {
        return service.ingestCsv(req.handle(), req.game(), req.csvContent());
    }

    @PostMapping("/ingest/seed")
    public ValgorithmService.IngestResult ingestSeed(@Valid @RequestBody ApiDtos.SeedIngestRequest req) {
        return service.ingestSeed(req.handle(), req.game(), req.matchCount(), req.seed(), req.tiltPenalty());
    }

    @PostMapping("/ingest/samples")
    public List<ValgorithmService.IngestResult> ingestSamples() {
        return service.ingestBundledRealSamples();
    }

    @GetMapping("/players/{handle}/ratings")
    public List<RatingSnapshotRecord> ratings(@PathVariable String handle) {
        return service.getRatings(handle);
    }

    @PostMapping("/pricing/live")
    public ValgorithmService.LivePricingResult priceLive(@Valid @RequestBody ApiDtos.LivePricingRequest req) {
        return service.priceLive(
            req.format(),
            req.scoreA(),
            req.scoreB(),
            req.aliveA(),
            req.aliveB(),
            req.objectivePlanted(),
            req.sideA(),
            req.skillDiffLogit(),
            req.loadoutA(),
            req.loadoutB(),
            req.tiltLogitPenaltyA()
        );
    }

    @PostMapping("/economy/recommend")
    public EconomyDpOptimiser.EconomyRecommendation recommendEconomy(
        @Valid @RequestBody ApiDtos.EconomyRequest req
    ) {
        return service.recommendEconomy(
            req.credits(),
            req.lossTier(),
            req.scoreA(),
            req.scoreB(),
            req.remainingRoundsInHalf(),
            req.sideA(),
            req.skillDiffLogit()
        );
    }

    @PostMapping("/economy/nash")
    public NashEconomySolver.NashRecommendation solveNashEconomy(
        @Valid @RequestBody ApiDtos.NashEconomyRequest req
    ) {
        return service.solveNashEconomy(
            req.creditsA(),
            req.lossTierA(),
            req.creditsB(),
            req.lossTierB(),
            req.remainingRoundsInHalf(),
            req.sideA(),
            req.skillDiffLogit()
        );
    }

    @GetMapping("/tilt/analysis")
    public TiltAnalysisEngine.TiltReport tiltAnalysis(
        @RequestParam String handle,
        @RequestParam(required = false) GameTitle game
    ) {
        return service.analyseTilt(handle, game);
    }

    @GetMapping("/tilt/hawkes")
    public HawkesTiltModel.HawkesTiltReport hawkesTiltAnalysis(
        @RequestParam String handle,
        @RequestParam(required = false) GameTitle game
    ) {
        return service.analyseHawkesTilt(handle, game);
    }

    @PostMapping("/backtest/run")
    public List<WalkForwardBacktester.BacktestResult> runBacktest(
        @Valid @RequestBody ApiDtos.BacktestRequest req
    ) {
        return service.runBacktest(req.handle(), req.game(), req.seed(), req.startingBankroll());
    }
}
