package dev.valgorithm.domain;

import java.time.Instant;

public record RatingSnapshotRecord(
    String handle,
    String matchId,
    String engine,
    double rating,
    Double rd,
    Double volatility,
    int priorLossStreak,
    Instant recordedAt
) {
}
