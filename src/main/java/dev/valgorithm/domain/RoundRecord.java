package dev.valgorithm.domain;

public record RoundRecord(
    int roundNumber,
    Side side,
    EconomyAction buyAction,
    EconomyAction oppBuyAction,
    int creditsBefore,
    int creditsAfter,
    int lossTierBefore,
    boolean bombPlanted,
    boolean won
) {
}
