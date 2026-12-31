package dev.valgorithm.domain;

public record PlayerStatsRecord(
    String playerHandle,
    MatchResult result,
    String agent,
    String placement,
    Integer rpAfter,
    Integer rpDelta,
    Integer kills,
    Integer deaths,
    Integer assists,
    Double kdRatio,
    Integer ddDelta,
    Integer acs,
    Double hsPct,
    Double trs,
    String badges,
    boolean dirty
) {
}
