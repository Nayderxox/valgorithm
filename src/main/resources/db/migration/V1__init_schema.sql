-- V1: Core relational schema (SQLite default; see db/migration-postgres/V1__init_schema.sql for PostgreSQL)

CREATE TABLE players (
    player_id INTEGER PRIMARY KEY AUTOINCREMENT,
    handle TEXT NOT NULL,
    game TEXT NOT NULL,
    region TEXT NOT NULL DEFAULT 'EU',
    created_at TEXT NOT NULL,
    UNIQUE (handle, game)
);

CREATE TABLE matches (
    match_id TEXT PRIMARY KEY,
    game TEXT NOT NULL,
    mode TEXT NOT NULL,
    map_name TEXT,
    played_at TEXT NOT NULL,
    rounds_for INTEGER,
    rounds_against INTEGER,
    is_overtime INTEGER NOT NULL DEFAULT 0,
    source TEXT NOT NULL,
    seed_tag TEXT
);

CREATE TABLE player_match_stats (
    match_id TEXT NOT NULL,
    player_id INTEGER NOT NULL,
    result TEXT NOT NULL,
    agent TEXT,
    placement TEXT,
    rp_after INTEGER,
    rp_delta INTEGER,
    kills INTEGER,
    deaths INTEGER,
    assists INTEGER,
    kd_ratio REAL,
    dd_delta INTEGER,
    acs INTEGER,
    hs_pct REAL,
    trs REAL,
    badges TEXT,
    is_dirty INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (match_id, player_id),
    FOREIGN KEY (match_id) REFERENCES matches(match_id) ON DELETE CASCADE,
    FOREIGN KEY (player_id) REFERENCES players(player_id) ON DELETE CASCADE
);

CREATE TABLE match_rounds (
    match_id TEXT NOT NULL,
    round_number INTEGER NOT NULL,
    side TEXT NOT NULL,
    buy_action TEXT NOT NULL,
    opp_buy_action TEXT NOT NULL,
    credits_before INTEGER NOT NULL,
    credits_after INTEGER NOT NULL,
    loss_tier_before INTEGER NOT NULL,
    bomb_planted INTEGER NOT NULL DEFAULT 0,
    won INTEGER NOT NULL,
    PRIMARY KEY (match_id, round_number),
    FOREIGN KEY (match_id) REFERENCES matches(match_id) ON DELETE CASCADE
);

CREATE TABLE rating_snapshots (
    snapshot_id INTEGER PRIMARY KEY AUTOINCREMENT,
    player_id INTEGER NOT NULL,
    match_id TEXT NOT NULL,
    engine TEXT NOT NULL,
    rating REAL NOT NULL,
    rd REAL,
    volatility REAL,
    prior_loss_streak INTEGER NOT NULL DEFAULT 0,
    recorded_at TEXT NOT NULL,
    UNIQUE (player_id, match_id, engine),
    FOREIGN KEY (player_id) REFERENCES players(player_id) ON DELETE CASCADE,
    FOREIGN KEY (match_id) REFERENCES matches(match_id) ON DELETE CASCADE
);

CREATE TABLE backtest_runs (
    run_id TEXT PRIMARY KEY,
    engine TEXT NOT NULL,
    game TEXT NOT NULL,
    seed INTEGER NOT NULL,
    total_matches INTEGER NOT NULL,
    bets_placed INTEGER NOT NULL,
    brier_score REAL NOT NULL,
    brier_skill_score REAL NOT NULL,
    log_loss REAL NOT NULL,
    ece_10bin REAL NOT NULL,
    starting_bankroll REAL NOT NULL,
    ending_bankroll REAL NOT NULL,
    roi REAL NOT NULL,
    created_at TEXT NOT NULL
);

CREATE TABLE backtest_bets (
    bet_id INTEGER PRIMARY KEY AUTOINCREMENT,
    run_id TEXT NOT NULL,
    match_id TEXT NOT NULL,
    predicted_prob REAL NOT NULL,
    market_implied_prob REAL NOT NULL,
    edge REAL NOT NULL,
    stake_fraction REAL NOT NULL,
    outcome INTEGER NOT NULL,
    pnl REAL NOT NULL,
    bankroll_after REAL NOT NULL,
    FOREIGN KEY (run_id) REFERENCES backtest_runs(run_id) ON DELETE CASCADE,
    FOREIGN KEY (match_id) REFERENCES matches(match_id) ON DELETE CASCADE
);

CREATE INDEX idx_matches_game_played_at ON matches (game, played_at);
CREATE INDEX idx_stats_player_result ON player_match_stats (player_id, result);
CREATE INDEX idx_snapshots_player_engine ON rating_snapshots (player_id, engine, recorded_at);
