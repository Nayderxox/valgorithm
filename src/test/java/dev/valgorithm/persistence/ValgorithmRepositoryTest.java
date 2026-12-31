package dev.valgorithm.persistence;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.valgorithm.domain.GameTitle;
import dev.valgorithm.domain.MatchMode;
import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import dev.valgorithm.domain.PlayerStatsRecord;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

class ValgorithmRepositoryTest {

    @TempDir
    Path tempDir;

    @Test
    void migrationsAndCausalStreakViewsWorkOnFreshSqlite() {
        String dbUrl = "jdbc:sqlite:" + tempDir.resolve("test-valgorithm.db").toAbsolutePath();
        DriverManagerDataSource dataSource = new DriverManagerDataSource(dbUrl);
        dataSource.setDriverClassName("org.sqlite.JDBC");

        Flyway.configure()
            .dataSource(dataSource)
            .locations("classpath:db/migration", "classpath:db/migration-views")
            .load()
            .migrate();

        JdbcClient jdbc = JdbcClient.create(dataSource);
        ValgorithmRepository repo = new ValgorithmRepository(jdbc);

        Instant t0 = Instant.parse("2026-06-01T10:00:00Z");
        // Sequence: Loss, Loss, Loss, Win, Loss -> priorLossStreak MUST be: 0, 1, 2, 3, 0
        List<MatchRecord> matches = List.of(
            match("m1", "Ascent", t0, MatchResult.LOSS, 0.8),
            match("m2", "Ascent", t0.plusSeconds(3600), MatchResult.LOSS, 0.6),
            match("m3", "Haven", t0.plusSeconds(7200), MatchResult.LOSS, 0.4),
            match("m4", "Haven", t0.plusSeconds(10800), MatchResult.WIN, 1.4),
            match("m5", "Bind", t0.plusSeconds(14400), MatchResult.LOSS, 0.9)
        );
        assertEquals(5, repo.saveMatches(matches));
        // Idempotent duplicate re-insert must report 0 newly inserted matches
        assertEquals(0, repo.saveMatches(matches));
        assertEquals(5, repo.countMatches());
        assertEquals(1, repo.countPlayers());

        List<ValgorithmRepository.StreakRow> streaks = repo.findPlayerStreaks("CausalPlayer");
        assertEquals(5, streaks.size());
        assertEquals(0, streaks.get(0).priorLossStreak());
        assertNull(streaks.get(0).rolling5Kd());
        assertEquals(1, streaks.get(1).priorLossStreak());
        assertEquals(0.8, streaks.get(1).rolling5Kd(), 1e-6);
        assertEquals(2, streaks.get(2).priorLossStreak());
        assertEquals(0.7, streaks.get(2).rolling5Kd(), 1e-6);
        assertEquals(3, streaks.get(3).priorLossStreak());
        assertEquals(0.6, streaks.get(3).rolling5Kd(), 1e-6);
        assertEquals(0, streaks.get(4).priorLossStreak());

        List<ValgorithmRepository.MapWinRateRow> mapRates = repo.findMapWinRates();
        assertEquals(3, mapRates.size());
        assertTrue(mapRates.stream().anyMatch(r -> r.mapName().equals("Haven") && r.wins() == 1 && r.losses() == 1));

        List<ValgorithmRepository.TiltBucketRow> buckets = repo.findTiltBuckets("CausalPlayer");
        assertEquals(4, buckets.size());
        assertEquals("0", buckets.get(0).streakBucket());
        assertEquals(2, buckets.get(0).games());
        assertEquals("3", buckets.get(3).streakBucket());
        assertEquals(1, buckets.get(3).wins());
    }

    private static MatchRecord match(String id, String map, Instant playedAt, MatchResult result, double kd) {
        return new MatchRecord(
            id,
            GameTitle.VALORANT,
            MatchMode.COMPETITIVE,
            map,
            playedAt,
            result == MatchResult.WIN ? 13 : 9,
            result == MatchResult.WIN ? 9 : 13,
            false,
            "test",
            null,
            new PlayerStatsRecord(
                "CausalPlayer", result, "Jett", "5th", null, null,
                14, 14, 4, kd, 0, 200, 22.0, 180.0, null, false
            ),
            List.of()
        );
    }
}
