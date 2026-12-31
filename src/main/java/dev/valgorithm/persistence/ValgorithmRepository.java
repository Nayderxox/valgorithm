package dev.valgorithm.persistence;

import dev.valgorithm.domain.EconomyAction;
import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import dev.valgorithm.domain.RatingSnapshotRecord;
import dev.valgorithm.domain.RoundRecord;
import dev.valgorithm.domain.Side;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/**
 * Relational persistence adapter using Spring {@link JdbcClient} and explicit SQL.
 * Zero JPA/Hibernate, zero SELECT *.
 */
@Repository
public class ValgorithmRepository {

    public record StreakRow(
        String handle,
        String game,
        String matchId,
        String playedAt,
        String result,
        int isWin,
        Double kdRatio,
        Double rolling5Kd,
        int priorLossStreak
    ) {
    }

    public record MapWinRateRow(
        String game,
        String mapName,
        int games,
        int wins,
        int losses,
        double winRate,
        Double avgKd
    ) {
    }

    public record TiltBucketRow(
        String handle,
        String game,
        String streakBucket,
        int bucketOrder,
        int games,
        int wins,
        double winRate,
        Double avgKd
    ) {
    }

    public record BacktestRunRow(
        String runId,
        String engine,
        String game,
        long seed,
        int totalMatches,
        int betsPlaced,
        double brierScore,
        double brierSkillScore,
        double logLoss,
        double ece10Bin,
        double startingBankroll,
        double endingBankroll,
        double roi,
        String createdAt
    ) {
    }

    public record BacktestBetRow(
        String runId,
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

    private final JdbcClient jdbc;

    public ValgorithmRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public long ensurePlayer(String handle, GameTitle game, Instant createdAt) {
        jdbc.sql("""
            INSERT INTO players (handle, game, region, created_at)
            VALUES (:handle, :game, 'EU', :createdAt)
            ON CONFLICT(handle, game) DO NOTHING
            """)
            .param("handle", handle)
            .param("game", game.name())
            .param("createdAt", createdAt.toString())
            .update();

        return jdbc.sql("SELECT player_id FROM players WHERE handle = :handle AND game = :game")
            .param("handle", handle)
            .param("game", game.name())
            .query(Long.class)
            .single();
    }

    @Transactional
    public int saveMatches(List<MatchRecord> matches) {
        int saved = 0;
        for (MatchRecord match : matches) {
            long playerId = ensurePlayer(match.stats().playerHandle(), match.game(), match.playedAt());
            int matchInserted = jdbc.sql("""
                INSERT INTO matches (
                    match_id, game, mode, map_name, played_at,
                    rounds_for, rounds_against, is_overtime, source, seed_tag
                )
                VALUES (
                    :matchId, :game, :mode, :mapName, :playedAt,
                    :roundsFor, :roundsAgainst, :isOvertime, :source, :seedTag
                )
                ON CONFLICT(match_id) DO NOTHING
                """)
                .param("matchId", match.matchId())
                .param("game", match.game().name())
                .param("mode", match.mode().name())
                .param("mapName", match.mapName())
                .param("playedAt", match.playedAt().toString())
                .param("roundsFor", match.roundsFor())
                .param("roundsAgainst", match.roundsAgainst())
                .param("isOvertime", match.overtime() ? 1 : 0)
                .param("source", match.source())
                .param("seedTag", match.seedTag())
                .update();

            PlayerStatsRecord s = match.stats();
            jdbc.sql("""
                INSERT INTO player_match_stats (
                    match_id, player_id, result, agent, placement,
                    rp_after, rp_delta, kills, deaths, assists,
                    kd_ratio, dd_delta, acs, hs_pct, trs, badges, is_dirty
                )
                VALUES (
                    :matchId, :playerId, :result, :agent, :placement,
                    :rpAfter, :rpDelta, :kills, :deaths, :assists,
                    :kdRatio, :ddDelta, :acs, :hsPct, :trs, :badges, :isDirty
                )
                ON CONFLICT(match_id, player_id) DO NOTHING
                """)
                .param("matchId", match.matchId())
                .param("playerId", playerId)
                .param("result", s.result().label())
                .param("agent", s.agent())
                .param("placement", s.placement())
                .param("rpAfter", s.rpAfter())
                .param("rpDelta", s.rpDelta())
                .param("kills", s.kills())
                .param("deaths", s.deaths())
                .param("assists", s.assists())
                .param("kdRatio", s.kdRatio())
                .param("ddDelta", s.ddDelta())
                .param("acs", s.acs())
                .param("hsPct", s.hsPct())
                .param("trs", s.trs())
                .param("badges", s.badges())
                .param("isDirty", s.dirty() ? 1 : 0)
                .update();

            for (RoundRecord round : match.rounds()) {
                jdbc.sql("""
                    INSERT INTO match_rounds (
                        match_id, round_number, side, buy_action, opp_buy_action,
                        credits_before, credits_after, loss_tier_before, bomb_planted, won
                    )
                    VALUES (
                        :matchId, :roundNumber, :side, :buyAction, :oppBuyAction,
                        :creditsBefore, :creditsAfter, :lossTierBefore, :bombPlanted, :won
                    )
                    ON CONFLICT(match_id, round_number) DO NOTHING
                    """)
                    .param("matchId", match.matchId())
                    .param("roundNumber", round.roundNumber())
                    .param("side", round.side().name())
                    .param("buyAction", round.buyAction().name())
                    .param("oppBuyAction", round.oppBuyAction().name())
                    .param("creditsBefore", round.creditsBefore())
                    .param("creditsAfter", round.creditsAfter())
                    .param("lossTierBefore", round.lossTierBefore())
                    .param("bombPlanted", round.bombPlanted() ? 1 : 0)
                    .param("won", round.won() ? 1 : 0)
                    .update();
            }
            if (matchInserted > 0) {
                saved++;
            }
        }
        return saved;
    }

    public List<MatchRecord> findMatchesForPlayer(String handle) {
        return findMatchesForPlayer(handle, null);
    }

    public List<MatchRecord> findMatchesForPlayer(String handle, GameTitle game) {
        String sql = game == null
            ? """
                SELECT
                    m.match_id, m.game, m.mode, m.map_name, m.played_at,
                    m.rounds_for, m.rounds_against, m.is_overtime, m.source, m.seed_tag,
                    p.handle, s.result, s.agent, s.placement, s.rp_after, s.rp_delta,
                    s.kills, s.deaths, s.assists, s.kd_ratio, s.dd_delta, s.acs,
                    s.hs_pct, s.trs, s.badges, s.is_dirty
                FROM matches m
                JOIN player_match_stats s ON s.match_id = m.match_id
                JOIN players p ON p.player_id = s.player_id
                WHERE p.handle = :handle
                ORDER BY m.played_at ASC, m.match_id ASC
                """
            : """
                SELECT
                    m.match_id, m.game, m.mode, m.map_name, m.played_at,
                    m.rounds_for, m.rounds_against, m.is_overtime, m.source, m.seed_tag,
                    p.handle, s.result, s.agent, s.placement, s.rp_after, s.rp_delta,
                    s.kills, s.deaths, s.assists, s.kd_ratio, s.dd_delta, s.acs,
                    s.hs_pct, s.trs, s.badges, s.is_dirty
                FROM matches m
                JOIN player_match_stats s ON s.match_id = m.match_id
                JOIN players p ON p.player_id = s.player_id
                WHERE p.handle = :handle AND m.game = :game
                ORDER BY m.played_at ASC, m.match_id ASC
                """;
        JdbcClient.StatementSpec spec = jdbc.sql(sql).param("handle", handle);
        if (game != null) {
            spec = spec.param("game", game.name());
        }
        return spec
            .query((rs, rowNum) -> {
                PlayerStatsRecord stats = new PlayerStatsRecord(
                    rs.getString("handle"),
                    MatchResult.fromLabel(rs.getString("result")),
                    rs.getString("agent"),
                    rs.getString("placement"),
                    toNullableInt(rs.getObject("rp_after")),
                    toNullableInt(rs.getObject("rp_delta")),
                    toNullableInt(rs.getObject("kills")),
                    toNullableInt(rs.getObject("deaths")),
                    toNullableInt(rs.getObject("assists")),
                    toNullableDouble(rs.getObject("kd_ratio")),
                    toNullableInt(rs.getObject("dd_delta")),
                    toNullableInt(rs.getObject("acs")),
                    toNullableDouble(rs.getObject("hs_pct")),
                    toNullableDouble(rs.getObject("trs")),
                    rs.getString("badges"),
                    rs.getInt("is_dirty") == 1
                );
                return new MatchRecord(
                    rs.getString("match_id"),
                    GameTitle.valueOf(rs.getString("game")),
                    MatchMode.valueOf(rs.getString("mode")),
                    rs.getString("map_name"),
                    Instant.parse(rs.getString("played_at")),
                    toNullableInt(rs.getObject("rounds_for")),
                    toNullableInt(rs.getObject("rounds_against")),
                    rs.getInt("is_overtime") == 1,
                    rs.getString("source"),
                    rs.getString("seed_tag"),
                    stats,
                    List.of()
                );
            })
            .list();
    }

    public List<RoundRecord> findRoundsForMatch(String matchId) {
        return jdbc.sql("""
            SELECT
                round_number, side, buy_action, opp_buy_action,
                credits_before, credits_after, loss_tier_before, bomb_planted, won
            FROM match_rounds
            WHERE match_id = :matchId
            ORDER BY round_number ASC
            """)
            .param("matchId", matchId)
            .query((rs, rowNum) -> new RoundRecord(
                rs.getInt("round_number"),
                Side.valueOf(rs.getString("side")),
                EconomyAction.valueOf(rs.getString("buy_action")),
                EconomyAction.valueOf(rs.getString("opp_buy_action")),
                rs.getInt("credits_before"),
                rs.getInt("credits_after"),
                rs.getInt("loss_tier_before"),
                rs.getInt("bomb_planted") == 1,
                rs.getInt("won") == 1
            ))
            .list();
    }

    @Transactional
    public void saveRatingSnapshots(List<RatingSnapshotRecord> snapshots) {
        for (RatingSnapshotRecord snap : snapshots) {
            Optional<Long> playerId = jdbc.sql("""
                SELECT p.player_id
                FROM players p
                JOIN matches m ON m.game = p.game
                WHERE p.handle = :handle AND m.match_id = :matchId
                """)
                .param("handle", snap.handle())
                .param("matchId", snap.matchId())
                .query(Long.class)
                .optional();
            if (playerId.isEmpty()) {
                continue;
            }
            jdbc.sql("""
                INSERT INTO rating_snapshots (
                    player_id, match_id, engine, rating, rd, volatility, prior_loss_streak, recorded_at
                )
                VALUES (
                    :playerId, :matchId, :engine, :rating, :rd, :volatility, :priorLossStreak, :recordedAt
                )
                ON CONFLICT(player_id, match_id, engine) DO UPDATE SET
                    rating = excluded.rating,
                    rd = excluded.rd,
                    volatility = excluded.volatility,
                    prior_loss_streak = excluded.prior_loss_streak,
                    recorded_at = excluded.recorded_at
                """)
                .param("playerId", playerId.get())
                .param("matchId", snap.matchId())
                .param("engine", snap.engine())
                .param("rating", snap.rating())
                .param("rd", snap.rd())
                .param("volatility", snap.volatility())
                .param("priorLossStreak", snap.priorLossStreak())
                .param("recordedAt", snap.recordedAt().toString())
                .update();
        }
    }

    public List<RatingSnapshotRecord> findRatingSnapshots(String handle) {
        return jdbc.sql("""
            SELECT
                p.handle, r.match_id, r.engine, r.rating, r.rd, r.volatility,
                r.prior_loss_streak, r.recorded_at
            FROM rating_snapshots r
            JOIN players p ON p.player_id = r.player_id
            WHERE p.handle = :handle
            ORDER BY r.recorded_at ASC, r.match_id ASC
            """)
            .param("handle", handle)
            .query((rs, rowNum) -> new RatingSnapshotRecord(
                rs.getString("handle"),
                rs.getString("match_id"),
                rs.getString("engine"),
                rs.getDouble("rating"),
                toNullableDouble(rs.getObject("rd")),
                toNullableDouble(rs.getObject("volatility")),
                rs.getInt("prior_loss_streak"),
                Instant.parse(rs.getString("recorded_at"))
            ))
            .list();
    }

    public List<StreakRow> findPlayerStreaks(String handle) {
        return jdbc.sql("""
            SELECT
                handle, game, match_id, played_at, result, is_win,
                kd_ratio, rolling_5_kd, prior_loss_streak
            FROM v_player_match_streaks
            WHERE handle = :handle
            ORDER BY played_at ASC, match_id ASC
            """)
            .param("handle", handle)
            .query((rs, rowNum) -> new StreakRow(
                rs.getString("handle"),
                rs.getString("game"),
                rs.getString("match_id"),
                rs.getString("played_at"),
                rs.getString("result"),
                rs.getInt("is_win"),
                toNullableDouble(rs.getObject("kd_ratio")),
                toNullableDouble(rs.getObject("rolling_5_kd")),
                rs.getInt("prior_loss_streak")
            ))
            .list();
    }

    public List<MapWinRateRow> findMapWinRates() {
        return jdbc.sql("""
            SELECT game, map_name, games, wins, losses, win_rate, avg_kd
            FROM v_map_win_rates
            ORDER BY game ASC, games DESC, map_name ASC
            """)
            .query((rs, rowNum) -> new MapWinRateRow(
                rs.getString("game"),
                rs.getString("map_name"),
                rs.getInt("games"),
                rs.getInt("wins"),
                rs.getInt("losses"),
                rs.getDouble("win_rate"),
                toNullableDouble(rs.getObject("avg_kd"))
            ))
            .list();
    }

    public List<TiltBucketRow> findTiltBuckets(String handle) {
        return jdbc.sql("""
            SELECT handle, game, streak_bucket, bucket_order, games, wins, win_rate, avg_kd
            FROM v_tilt_buckets
            WHERE handle = :handle
            ORDER BY bucket_order ASC
            """)
            .param("handle", handle)
            .query((rs, rowNum) -> new TiltBucketRow(
                rs.getString("handle"),
                rs.getString("game"),
                rs.getString("streak_bucket"),
                rs.getInt("bucket_order"),
                rs.getInt("games"),
                rs.getInt("wins"),
                rs.getDouble("win_rate"),
                toNullableDouble(rs.getObject("avg_kd"))
            ))
            .list();
    }

    @Transactional
    public void saveBacktestRun(BacktestRunRow run, List<BacktestBetRow> bets) {
        jdbc.sql("""
            INSERT INTO backtest_runs (
                run_id, engine, game, seed, total_matches, bets_placed,
                brier_score, brier_skill_score, log_loss, ece_10bin,
                starting_bankroll, ending_bankroll, roi, created_at
            )
            VALUES (
                :runId, :engine, :game, :seed, :totalMatches, :betsPlaced,
                :brierScore, :brierSkillScore, :logLoss, :ece10Bin,
                :startingBankroll, :endingBankroll, :roi, :createdAt
            )
            """)
            .param("runId", run.runId())
            .param("engine", run.engine())
            .param("game", run.game())
            .param("seed", run.seed())
            .param("totalMatches", run.totalMatches())
            .param("betsPlaced", run.betsPlaced())
            .param("brierScore", run.brierScore())
            .param("brierSkillScore", run.brierSkillScore())
            .param("logLoss", run.logLoss())
            .param("ece10Bin", run.ece10Bin())
            .param("startingBankroll", run.startingBankroll())
            .param("endingBankroll", run.endingBankroll())
            .param("roi", run.roi())
            .param("createdAt", run.createdAt())
            .update();

        for (BacktestBetRow bet : bets) {
            jdbc.sql("""
                INSERT INTO backtest_bets (
                    run_id, match_id, predicted_prob, market_implied_prob,
                    edge, stake_fraction, outcome, pnl, bankroll_after
                )
                VALUES (
                    :runId, :matchId, :predictedProb, :marketImpliedProb,
                    :edge, :stakeFraction, :outcome, :pnl, :bankrollAfter
                )
                """)
                .param("runId", bet.runId())
                .param("matchId", bet.matchId())
                .param("predictedProb", bet.predictedProb())
                .param("marketImpliedProb", bet.marketImpliedProb())
                .param("edge", bet.edge())
                .param("stakeFraction", bet.stakeFraction())
                .param("outcome", bet.outcome())
                .param("pnl", bet.pnl())
                .param("bankrollAfter", bet.bankrollAfter())
                .update();
        }
    }

    public int countMatches() {
        return jdbc.sql("SELECT COUNT(*) FROM matches")
            .query(Integer.class)
            .single();
    }

    public int countPlayers() {
        return jdbc.sql("SELECT COUNT(*) FROM players")
            .query(Integer.class)
            .single();
    }

    private static Integer toNullableInt(Object value) {
        if (value == null) {
            return null;
        }
        return ((Number) value).intValue();
    }

    private static Double toNullableDouble(Object value) {
        if (value == null) {
            return null;
        }
        return ((Number) value).doubleValue();
    }
}
