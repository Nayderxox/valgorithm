package dev.valgorithm.domain;

import java.time.Instant;
import java.util.List;

public record MatchRecord(
    String matchId,
    GameTitle game,
    MatchMode mode,
    String mapName,
    Instant playedAt,
    Integer roundsFor,
    Integer roundsAgainst,
    boolean overtime,
    String source,
    String seedTag,
    PlayerStatsRecord stats,
    List<RoundRecord> rounds
) {
    public MatchRecord {
        rounds = rounds == null ? List.of() : List.copyOf(rounds);
    }
}
