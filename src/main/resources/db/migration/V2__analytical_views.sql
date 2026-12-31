-- V2: Strictly causal analytical views using SQL window functions

-- Strictly causal per-match streak and rolling 5-match K/D (never peeks at current or future rows).
CREATE VIEW v_player_match_streaks AS
WITH ordered AS (
    SELECT
        p.player_id,
        p.handle,
        m.game,
        m.mode,
        m.map_name,
        m.match_id,
        m.played_at,
        s.result,
        s.kd_ratio,
        CASE WHEN s.result = 'Loss' THEN 1 ELSE 0 END AS is_loss,
        CASE WHEN s.result = 'Win' THEN 1 ELSE 0 END AS is_win,
        LAG(CASE WHEN s.result = 'Loss' THEN 1 ELSE 0 END, 1, 0) OVER (
            PARTITION BY p.player_id, m.game
            ORDER BY m.played_at ASC, m.match_id ASC
        ) AS prev_is_loss,
        AVG(s.kd_ratio) OVER (
            PARTITION BY p.player_id, m.game
            ORDER BY m.played_at ASC, m.match_id ASC
            ROWS BETWEEN 5 PRECEDING AND 1 PRECEDING
        ) AS rolling_5_kd,
        ROW_NUMBER() OVER (
            PARTITION BY p.player_id, m.game
            ORDER BY m.played_at ASC, m.match_id ASC
        ) AS seq_num
    FROM player_match_stats s
    JOIN players p ON p.player_id = s.player_id
    JOIN matches m ON m.match_id = s.match_id
    WHERE s.result IN ('Win', 'Loss')
),
win_markers AS (
    SELECT
        player_id,
        handle,
        game,
        mode,
        map_name,
        match_id,
        played_at,
        result,
        kd_ratio,
        is_loss,
        is_win,
        rolling_5_kd,
        seq_num,
        SUM(CASE WHEN is_win = 1 THEN 1 ELSE 0 END) OVER (
            PARTITION BY player_id, game
            ORDER BY seq_num ASC
            ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
        ) AS prior_win_group
    FROM ordered
),
streak_calc AS (
    SELECT
        player_id,
        handle,
        game,
        mode,
        map_name,
        match_id,
        played_at,
        result,
        kd_ratio,
        is_win,
        rolling_5_kd,
        seq_num,
        COALESCE(prior_win_group, 0) AS grp,
        SUM(CASE WHEN is_loss = 1 THEN 1 ELSE 0 END) OVER (
            PARTITION BY player_id, game, COALESCE(prior_win_group, 0)
            ORDER BY seq_num ASC
            ROWS BETWEEN UNBOUNDED PRECEDING AND 1 PRECEDING
        ) AS raw_prior_loss_streak
    FROM win_markers
)
SELECT
    player_id,
    handle,
    game,
    mode,
    map_name,
    match_id,
    played_at,
    result,
    is_win,
    kd_ratio,
    rolling_5_kd,
    COALESCE(raw_prior_loss_streak, 0) AS prior_loss_streak
FROM streak_calc;

CREATE VIEW v_map_win_rates AS
SELECT
    m.game,
    COALESCE(m.map_name, 'UNKNOWN') AS map_name,
    COUNT(*) AS games,
    SUM(CASE WHEN s.result = 'Win' THEN 1 ELSE 0 END) AS wins,
    SUM(CASE WHEN s.result = 'Loss' THEN 1 ELSE 0 END) AS losses,
    ROUND(
        1.0 * SUM(CASE WHEN s.result = 'Win' THEN 1 ELSE 0 END) / COUNT(*),
        4
    ) AS win_rate,
    ROUND(AVG(s.kd_ratio), 3) AS avg_kd
FROM player_match_stats s
JOIN matches m ON m.match_id = s.match_id
WHERE s.result IN ('Win', 'Loss')
GROUP BY m.game, COALESCE(m.map_name, 'UNKNOWN');

CREATE VIEW v_tilt_buckets AS
SELECT
    handle,
    game,
    CASE
        WHEN prior_loss_streak >= 4 THEN '4+'
        ELSE CAST(prior_loss_streak AS TEXT)
    END AS streak_bucket,
    CASE
        WHEN prior_loss_streak >= 4 THEN 4
        ELSE prior_loss_streak
    END AS bucket_order,
    COUNT(*) AS games,
    SUM(is_win) AS wins,
    ROUND(1.0 * SUM(is_win) / COUNT(*), 4) AS win_rate,
    ROUND(AVG(kd_ratio), 3) AS avg_kd
FROM v_player_match_streaks
GROUP BY
    handle,
    game,
    CASE
        WHEN prior_loss_streak >= 4 THEN '4+'
        ELSE CAST(prior_loss_streak AS TEXT)
    END,
    CASE
        WHEN prior_loss_streak >= 4 THEN 4
        ELSE prior_loss_streak
    END;
