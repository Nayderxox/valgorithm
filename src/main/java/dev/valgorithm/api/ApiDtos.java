package dev.valgorithm.api;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.Side;
import dev.valgorithm.engine.markov.MatchMarkovEngine;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

public final class ApiDtos {

    private ApiDtos() {
    }

    public record CsvIngestRequest(
        @NotBlank String handle,
        @NotNull GameTitle game,
        @NotBlank String csvContent
    ) {
    }

    public record SeedIngestRequest(
        @NotBlank String handle,
        @NotNull GameTitle game,
        @Min(10) @Max(1000) int matchCount,
        long seed,
        @DecimalMin("0.0") @DecimalMax("1.0") double tiltPenalty
    ) {
    }

    public record LivePricingRequest(
        @NotNull MatchMarkovEngine.Format format,
        @Min(0) @Max(24) int scoreA,
        @Min(0) @Max(24) int scoreB,
        @Min(0) @Max(5) int aliveA,
        @Min(0) @Max(5) int aliveB,
        boolean objectivePlanted,
        @NotNull Side sideA,
        @DecimalMin("-3.0") @DecimalMax("3.0") double skillDiffLogit,
        @DecimalMin("0.1") @DecimalMax("1.0") double loadoutA,
        @DecimalMin("0.1") @DecimalMax("1.0") double loadoutB,
        @DecimalMin("0.0") @DecimalMax("2.0") double tiltLogitPenaltyA
    ) {
    }

    public record EconomyRequest(
        @Min(0) @Max(9000) int credits,
        @Min(0) @Max(2) int lossTier,
        @Min(0) @Max(12) int scoreA,
        @Min(0) @Max(12) int scoreB,
        @Min(1) @Max(12) int remainingRoundsInHalf,
        @NotNull Side sideA,
        @DecimalMin("-3.0") @DecimalMax("3.0") double skillDiffLogit
    ) {
    }

    public record NashEconomyRequest(
        @Min(0) @Max(9000) int creditsA,
        @Min(0) @Max(2) int lossTierA,
        @Min(0) @Max(9000) int creditsB,
        @Min(0) @Max(2) int lossTierB,
        @Min(1) @Max(6) int remainingRoundsInHalf,
        @NotNull Side sideA,
        @DecimalMin("-3.0") @DecimalMax("3.0") double skillDiffLogit
    ) {
    }

    public record BacktestRequest(
        @NotBlank String handle,
        @NotNull GameTitle game,
        long seed,
        @DecimalMin("10.0") @DecimalMax("1000000.0") double startingBankroll
    ) {
    }
}
