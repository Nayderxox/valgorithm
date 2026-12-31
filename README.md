# Valgorithm

[![CI](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml/badge.svg)](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml)
[![Release v1.0.0](https://img.shields.io/badge/release-v1.0.0-blue.svg)](pom.xml)
[![Java 21+](https://img.shields.io/badge/java-21%2B-orange.svg)](https://adoptium.net/)
[![Spring Boot 3.5.5](https://img.shields.io/badge/spring%20boot-3.5.5-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Coverage 92.2%](https://img.shields.io/badge/JaCoCo-92.2%25-brightgreen.svg)](pom.xml)
[![Static Analysis](https://img.shields.io/badge/Checkstyle%20%2B%20SpotBugs-0%20issues-brightgreen.svg)](pom.xml)

**Competitive Esports Match Predictor, 2-Player Nash Economy Optimiser, Behavioural Tilt Engine & Live Pricing Platform** — built with **Java 21, Spring Boot 3.5.5, Flyway, and Relational SQL** (zero-install SQLite default + native PostgreSQL migration track).

Valgorithm ingests competitive **Valorant** & **Rainbow Six Siege** match histories into a relational SQL database, estimates player skill via **Elo** and exact **Mark Glickman (2012) Glicko-2**, prices live round and match win probabilities via **absorbing Markov chains** (exact attacker–defender duality + closed-form win-by-2 overtime), detects session-clustered behavioural tilt via **time-decaying Hawkes intensity** and **L2-regularised Newton-Raphson IRLS**, solves round-by-round weapon buys via **4D Bellman Dynamic Programming** and a **2-player zero-sum Nash Markov Game**, and evaluates betting/pricing edges via strictly **zero-lookahead walk-forward Kelly backtests**.

---

## Architecture

```mermaid
flowchart LR
    UI["Quant Dark Dashboard\nVanilla HTML/CSS/SVG\n(Zero Build Tools)"] --> API["REST API (/api/v1)\nValgorithmController\nJakarta Validation · RFC 7807"]
    API --> SVC["ValgorithmService\nSeed & Benchmark CLI Runners"]
    SVC --> ING["Ingestion Layer\nR6 & Valorant Dirty-Row CSV Parsers\n392 Real Sample Matches · Seeded Generator"]
    SVC --> ENG["Pure Java 21 Mathematical Core (Zero Spring / Zero SQL)\nElo · Glicko-2 · 72-State Round & Match Markov\nHawkes Decay + IRLS Tilt · Empirical-Bayes Map Priors\n4D Bellman Economy DP · 2P Nash Regret-Matching Game\nKelly Sizer · Brier / BSS / 10-Bin ECE Walk-Forward Backtester"]
    SVC --> REPO["ValgorithmRepository\nSpring JdbcClient (Explicit SQL · Zero JPA)"]
    REPO --> DB["Relational SQL (Flyway V1/V2)\nSQLite (zero-install default) · PostgreSQL (profile: postgres)\nCausal Window Views (LAG / SUM OVER)"]
```

### Key Engineering Decisions
- **Strict Hexagonal Boundary:** `dev.valgorithm.domain.*` and `dev.valgorithm.engine.*` have **zero** Spring and **zero** `java.sql`/`javax.sql` imports, automatically enforced by `ArchitectureBoundaryTest`. All stochastic paths use explicitly seeded `SplittableRandom`.
- **Exact Absorbing Markov Pricing:** `RoundMarkovEngine` solves all 72 non-terminal `(aliveA, aliveB, objectivePlanted)` states via exact DAG backward induction satisfying exact attacker–defender duality ($P_{\text{att}}(a,b) + P_{\text{def}}(b,a) = 1.0 \pm 10^{-12}$). `MatchMarkovEngine` handles Valorant Competitive win-by-2 OT (`13-12`, `14-13`), Swiftplay sudden-death `4-4`, and R6 Ranked First-to-5 alternating OT, with live round conditioning via law of total probability.
- **4D Bellman Economy DP + 2-Player Nash Equilibrium:** `EconomyDpOptimiser` tracks `(remainingRounds, winsSoFar, creditBucket, lossTier)` anchored directly to `MatchMarkovEngine` match win probability in `[0, 1]` (`5.05 ms` for full 12-round horizon). `NashEconomySolver` solves the joint 2-player zero-sum Markov Game via CFR+/Regret Matching (`exploitability = 0.00000`).
- **Time-Decaying Hawkes Behavioural Tilt:** `HawkesTiltModel` accumulates exponential-decay loss excitation $\lambda_{\text{tilt}}(t_i) = \sum_{j<i, y_j=0} \exp(-(t_i - t_j)/\tau)$ alongside Empirical-Bayes map win-rate shrinkage ($\kappa = 8.0$) and 5-parameter damped Newton-Raphson IRLS.
- **Zero-Lookahead Backtesting:** `WalkForwardBacktester` updates Elo, Glicko-2, map priors, and online IRLS/Hawkes coefficients strictly from matches $0 \dots t-1$ (verified by automated bit-identical future-mutation regression test).

---

## Reproducible Benchmarks

Reproduce every number below on your own machine with one command:
```powershell
mvn -B clean verify
java -jar target/valgorithm.jar --valgorithm.bench=true --spring.main.web-application-type=none
```

### 1. Real Competitive Match Histories (392 Bundled Matches — Zero PII)
| Dataset | Matches | Rating Snapshots | Hawkes Tilt $\beta_{\text{Hawkes}}$ ($\tau=3\text{h}$) | Cold vs Tilted $p$-value | Maps |
| :--- | ---: | ---: | ---: | ---: | ---: |
| **R6 Siege Ranked (`r6_ranked_267.csv`)** | 267 (253 decided) | 506 | **$-0.1262$** ($\bar{\lambda}=2.205$) | **`0.0499`** ($< 0.05$) | 25 |
| **Valorant Swiftplay (`valorant_swiftplay_125.csv`)** | 125 | 250 | $+0.1197$ (streak $\beta=-0.1646$) | `0.3963` | 13 |

*Finding on real R6 Ranked history:* flat consecutive-loss counting (`streakW = +0.0282`) missed behavioural tilt because multi-day gaps reset arousal, whereas continuous-time Hawkes loss bursts ($\tau = 3\text{h}$) recovered a statistically significant win-rate depression ($p = 0.0499$).

### 2. Zero-Lookahead Walk-Forward Backtest (500-Match Seeded Valorant Competitive, Seed `20261231`)
| Strategy | Bets | Brier ↓ | BSS ↑ | Log-Loss ↓ | ECE (10-bin) ↓ | ROI | Sharpe | Max Drawdown |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| `RAW_ELO` | 79 | **0.1235** | **0.4714** | **0.4058** | **0.0356** | +369.96% | 6.67 | 5.00% |
| `GLICKO2_MARKOV_TILT` | 10 | 0.1257 | 0.4621 | 0.4103 | 0.0445 | +30.62% | 3.22 | **1.16%** |
| `GLICKO2_HAWKES_TILT` | 16 | 0.1320 | 0.4352 | 0.4289 | 0.0545 | +33.97% | 2.77 | 2.83% |
| `MARKET_IMPLIED` (lagged vig baseline) | 0 | 0.1463 | 0.3736 | 0.4655 | 0.0393 | 0.00% | 0.00 | 0.00% |

### 3. Real R6 Ranked Walk-Forward Backtest (253 Decided Matches)
- `RAW_ELO`: Brier `0.2402`, ECE `0.0429`, ROI `+17.29%`, MaxDD `7.14%`
- `GLICKO2_HAWKES_TILT`: Brier `0.2485`, ROI `+6.96%`, MaxDD **`0.97%`**
- `MARKET_IMPLIED`: Brier `0.2422`, ECE `0.0625`

### 4. Economy Optimisation Latency & Nash Equilibrium
- **4D Bellman DP (12-round half horizon):** `5.05 ms` (`5,049 µs`), bounded match win prob `[0, 1]`
- **2-Player Zero-Sum Nash Markov Game (6-round horizon):** `96.4 ms`, **exploitability gap `0.00000`**

---

## Quick Start

```powershell
# 1. Build & run all quality gates (Enforcer, -Werror, Checkstyle, SpotBugs, JaCoCo, 24 JUnit tests)
mvn -B clean verify

# 2. Validate vanilla frontend JS syntax
node --check src/main/resources/static/app.js

# 3. Launch web server + interactive Quant SVG Dashboard (http://localhost:8080)
mvn spring-boot:run -Dspring-boot.run.arguments="--valgorithm.seed=true"
```

### Optional PostgreSQL Profile
```powershell
$env:VALGORITHM_PG_URL="jdbc:postgresql://localhost:5432/valgorithm"
$env:VALGORITHM_PG_USER="valgorithm"
$env:VALGORITHM_PG_PASSWORD="valgorithm"
mvn spring-boot:run -Dspring-boot.run.profiles=postgres
```

---

## REST API (`/api/v1`)

| Method | Path | Purpose |
| :--- | :--- | :--- |
| `GET` | `/api/v1/health` | Service status, match & player counts |
| `POST` | `/api/v1/ingest/samples` | Load bundled 392 real R6 + Valorant matches (zero PII) |
| `POST` | `/api/v1/ingest/csv` | Ingest R6 or Valorant tracker CSV exports (handles dirty rows, Rollbacks, OT) |
| `POST` | `/api/v1/ingest/seed` | Generate deterministic seeded synthetic matches with planted tilt |
| `GET` | `/api/v1/players/{handle}/ratings` | Elo & Glicko-2 ($\mu$, RD, $\sigma$) trajectory |
| `POST` | `/api/v1/pricing/live` | Live round-conditioned absorbing Markov win prob + fair odds + OT prob |
| `POST` | `/api/v1/economy/recommend` | 4D score-tracking Bellman DP buy recommendation (`ECO`..`FULL_BUY`) |
| `POST` | `/api/v1/economy/nash` | 2-player zero-sum Nash equilibrium mixed buy strategy + exploitability gap |
| `GET` | `/api/v1/tilt/analysis?handle=...` | Streak buckets (`0..4+`), Wilson 95% CIs, proportion z-test, IRLS weights |
| `GET` | `/api/v1/tilt/hawkes?handle=...` | Continuous-time Hawkes tilt decay ($\tau=3\text{h}$) + Empirical-Bayes map priors |
| `POST` | `/api/v1/backtest/run` | Walk-forward 4-strategy comparison (equity curves, 10-bin reliability, Sharpe, MaxDD) |

---

## Quality Gates
- **Maven Enforcer `3.5.0`:** Java 21+, Maven 3.9+
- **Compiler:** `-Xlint:all,-processing -Werror -parameters`
- **Checkstyle `3.6.0` (Checkstyle `10.21.1`):** 0 violations (Hive ruleset)
- **SpotBugs `4.9.8.5`:** `Max` effort, `Medium` threshold — **0 bugs, 0 errors**
- **JaCoCo `0.8.12`:** **`92.22%`** bundle instruction coverage (`economy 98.0%`, `rating 97.0%`, `tilt 96.8%`, `pricing 96.1%`, `api 99.4%`, `markov 89.2%`)
