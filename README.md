# Valgorithm

[![CI](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml/badge.svg)](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml)
[![Release v1.1.0](https://img.shields.io/badge/release-v1.1.0-blue.svg)](pom.xml)
[![Java 21+](https://img.shields.io/badge/java-21%2B-orange.svg)](https://adoptium.net/)
[![Spring Boot 3.5.5](https://img.shields.io/badge/spring%20boot-3.5.5-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Coverage 91.3%](https://img.shields.io/badge/JaCoCo-91.3%25-brightgreen.svg)](pom.xml)
[![Static Analysis](https://img.shields.io/badge/Checkstyle%20%2B%20SpotBugs-0%20issues-brightgreen.svg)](pom.xml)

**Competitive Esports Match Predictor, 2-Player Nash Economy Optimiser, Behavioural Tilt Engine & Live Pricing Platform** — built with **Java 21, Spring Boot 3.5.5, Flyway, and Relational SQL** (zero-install SQLite default + native PostgreSQL migration track).

Valgorithm ingests competitive **Valorant** & **Rainbow Six Siege** match histories into a relational SQL database, estimates player skill via **Elo** and exact **Mark Glickman (2012) Glicko-2**, prices live round and match win probabilities via **absorbing Markov chains** (exact attacker–defender duality + closed-form win-by-2 overtime), detects session-clustered behavioural tilt via **mean-centered time-decaying Hawkes intensity** and **L2-regularised Newton-Raphson IRLS**, solves round-by-round weapon buys via **4D Bellman Dynamic Programming** and a **2-player zero-sum Nash Markov Game**, and evaluates pricing edges via strictly **zero-lookahead walk-forward Kelly backtests**.

---

## Measured Results & Visuals

![Valgorithm Walk-Forward Backtest and Reliability Diagram](docs/assets/backtest_calibration.svg)

![Real R6 Ranked Hawkes Tilt and Empirical-Bayes Map Priors](docs/assets/real_r6_hawkes.svg)

---

## Architecture

```mermaid
flowchart LR
    UI["Quant Dark Dashboard\nVanilla HTML/CSS/SVG\n(Zero Build Tools)"] --> API["REST API (/api/v1)\nValgorithmController + SecurityHeadersFilter\nJakarta Validation · RFC 7807 ProblemDetail"]
    API --> SVC["ValgorithmService\nSeed & Benchmark CLI Runners"]
    SVC --> ING["Ingestion Layer\nR6 & Valorant Dirty-Row CSV Parsers\n392 Real Sample Matches · Session-Clustered Generator"]
    SVC --> ENG["Pure Java 21 Mathematical Core (Zero Spring / Zero SQL)\nElo (MOV-guarded) · Glicko-2 · 72-State Round & Match Markov\nMean-Centered Hawkes + IRLS · Empirical-Bayes Map Priors\n4D Bellman Economy DP · 2P Nash Saddle/CFR+ Game\nKelly Sizer · Brier / BSS / 10-Bin ECE Walk-Forward Backtester"]
    SVC --> REPO["ValgorithmRepository\nSpring JdbcClient (Explicit SQL · Zero JPA)"]
    REPO --> DB["Relational SQL (Flyway V1/V2)\nSQLite (zero-install default) · PostgreSQL (profile: postgres)\nCausal Window Views (LAG / SUM OVER)"]
```

### Key Engineering & Quantitative Decisions
- **Strict Hexagonal Boundary:** `dev.valgorithm.domain.*` and `dev.valgorithm.engine.*` have **zero** Spring and **zero** `java.sql`/`javax.sql` imports, automatically enforced by `ArchitectureBoundaryTest`. All stochastic paths use explicitly seeded `SplittableRandom`.
- **Exact Absorbing Markov Pricing:** `RoundMarkovEngine` solves all 72 non-terminal `(aliveA, aliveB, objectivePlanted)` states via exact DAG backward induction satisfying exact attacker–defender duality ($P_{\text{att}}(a,b) + P_{\text{def}}(b,a) = 1.0 \pm 10^{-12}$). `MatchMarkovEngine` handles Valorant Competitive win-by-2 OT (`13-12`, `14-13`), Swiftplay sudden-death `4-4`, and R6 Ranked First-to-5 alternating OT, with live round conditioning via law of total probability.
- **4D Bellman Economy DP + Fast 2-Player Nash Equilibrium:** `EconomyDpOptimiser` tracks `(remainingRounds, winsSoFar, creditBucket, lossTier)` with authentic Valorant consecutive loss-bonus reset on win, anchored directly to `MatchMarkovEngine` match win probability in `[0, 1]` (**`4.76 ms`** for full 12-round horizon). `NashEconomySolver` combines an $O(m \cdot n)$ **pure saddle-point fast path** with **CFR+/Regret Matching** for non-saddle mixed equilibria (**`10.1 ms`**, **exploitability `0.00000`**; Matching Pennies mixed-equilibrium unit-verified).
- **Mean-Centered Hawkes Tilt & Side-Asymmetric Markov Propagation:** `HawkesTiltModel` accumulates exponential-decay loss excitation $\lambda_{\text{tilt}}(t_i) = \sum_{j<i, y_j=0} \exp(-(t_i - t_j)/\tau)$ ($\tau = 3\text{h}$) alongside Empirical-Bayes map win-rate shrinkage ($\kappa = 8.0$). Adjustments stacked on top of Glicko-2 are **mean-centered around strictly causal running means** so marginal calibration (ECE) is preserved, converted via the match-to-round Jacobian, and propagated through side-asymmetric `(attack, defense)` Markov match probabilities.
- **Zero-Lookahead Backtesting (Zero Bookmaker Leakage):** `WalkForwardBacktester` updates Elo, Glicko-2, running tilt baselines, map priors, and online IRLS/Hawkes coefficients strictly from matches $0 \dots t-1$ (verified by bit-identical future-mutation regression test). The simulated bookmaker quotes strictly from a **lagged public consensus Elo** (`K=18`, no MOV, blind to RD, Hawkes bursts, and map affinities) — never leaking proprietary model outputs. Reports true **per-bet Sharpe** ($\mu/\sigma$, not $N$-inflated $t$-stats).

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

### 2. Zero-Lookahead Walk-Forward Backtest (500-Match Valorant Competitive, Seed `20261231`)
Session-clustered match schedule (2–5 games per session, 14–36h breaks between sessions) with acute intra-session Hawkes tilt and player map affinities, priced against a lagged public Elo bookmaker (`4.5%` vig):

| Strategy | Bets | Brier ↓ | BSS ↑ | Log-Loss ↓ | ECE (10-bin) ↓ | ROI | Per-Bet Sharpe | Max Drawdown |
| :--- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |
| **`GLICKO2_HAWKES_TILT`** | 224 | **0.1310** | **0.3979** | **0.4178** | **0.0315** | +1161.42% | 0.285 | 22.49% |
| `RAW_ELO` | 139 | 0.1371 | 0.3701 | 0.4324 | 0.0404 | +249.46% | **0.324** | **15.68%** |
| `GLICKO2_MARKOV_TILT` | 170 | 0.1380 | 0.3656 | 0.4342 | 0.0449 | +478.02% | 0.240 | 32.67% |
| `MARKET_IMPLIED` (lagged public book) | 0 | 0.1476 | 0.3219 | 0.4561 | 0.0704 | 0.00% | 0.000 | 0.00% |

### 3. Honest Bias–Variance Note on Real R6 Ranked Backtest (`253` Decided Matches)
- `RAW_ELO`: **Brier `0.2402`**, **ECE `0.0429`**, ROI `+7.89%`, Per-Bet Sharpe `0.095`, MaxDD `15.29%`
- `MARKET_IMPLIED`: Brier `0.2412`, ECE `0.0415`
- `GLICKO2_MARKOV_TILT`: Brier `0.2433`, ECE `0.0710`, ROI `-19.15%`
- `GLICKO2_HAWKES_TILT`: Brier `0.2472`, ECE `0.1261`, ROI `-8.28%`

*Why simpler Elo wins on the 253-match real scrape:* tracker.gg coarsens historical match timestamps to `"1mo ago"` / `"2w ago"` buckets (destroying exact inter-game minutes needed for continuous-time $\tau=3\text{h}$ decay) and spreads 253 matches across **25 distinct R6 maps** (~10 games/map). While Hawkes decay still identifies a statistically significant loss-burst signal ($p = 0.0499$), fitting 5 online IRLS weights + 25 map priors on 253 coarse-timestamp rows incurs higher variance than low-dimensional MOV Elo — illustrating why timestamp resolution and sample complexity matter in real quant deployment.

### 4. Economy Optimisation Latency & Nash Equilibrium
- **4D Bellman DP (12-round half horizon):** **`4.76 ms`** (`4,758 µs`), bounded match win prob `[0, 1]`
- **2-Player Zero-Sum Nash Markov Game (6-round horizon):** **`10.1 ms`** (`10,141 µs`), **exploitability gap `0.00000`**

---

## Quick Start

```powershell
# 1. Build & run all quality gates (Enforcer, -Werror, Checkstyle, SpotBugs, JaCoCo, JUnit 5 + MockMvc)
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
| `GET` | `/api/v1/health` | Service status, match & player counts (+ defensive CSP/frame headers) |
| `POST` | `/api/v1/ingest/samples` | Load bundled 392 real R6 + Valorant matches (zero PII) |
| `POST` | `/api/v1/ingest/csv` | Ingest R6 or Valorant tracker CSV exports (handles dirty rows, Rollbacks, OT) |
| `POST` | `/api/v1/ingest/seed` | Generate deterministic seeded session-clustered synthetic matches |
| `GET` | `/api/v1/players/{handle}/ratings` | Elo & Glicko-2 ($\mu$, RD, $\sigma$) trajectory |
| `POST` | `/api/v1/pricing/live` | Live round-conditioned absorbing Markov win prob + fair odds + OT prob |
| `POST` | `/api/v1/economy/recommend` | 4D score-tracking Bellman DP buy recommendation (`ECO`..`FULL_BUY`) |
| `POST` | `/api/v1/economy/nash` | 2-player zero-sum Nash equilibrium mixed buy strategy + exploitability gap |
| `GET` | `/api/v1/tilt/analysis?handle=...&game=...` | Streak buckets (`0..4+`), Wilson 95% CIs, proportion z-test, IRLS weights |
| `GET` | `/api/v1/tilt/hawkes?handle=...&game=...` | Continuous-time Hawkes tilt decay ($\tau=3\text{h}$) + Empirical-Bayes map priors |
| `POST` | `/api/v1/backtest/run` | Walk-forward 4-strategy comparison (equity curves, 10-bin reliability, Sharpe, MaxDD) |

---

## Quality Gates (Verified on Ubuntu & Windows CI)
- **Maven Enforcer `3.5.0`:** Java 21+, Maven 3.9+
- **Compiler:** `-Xlint:all,-processing -Werror -parameters`
- **Checkstyle `3.6.0` (Checkstyle `10.21.1`):** 0 violations
- **SpotBugs `4.9.8.5`:** `Max` effort, `Medium` threshold — **0 bugs, 0 errors**
- **JaCoCo `0.8.12`:** **`91.32%`** bundle instruction coverage (`api 99.0%`, `domain 98.9%`, `economy 98.1%`, `ingestion 98.0%`, `rating 97.1%`, `pricing 96.1%`, `tilt 95.4%`, `persistence 94.6%`, `markov 89.2%`), enforced at `>= 80%` bundle / `>= 85%` engine
- **Security Hardening:** Strict `Content-Security-Policy`, `X-Content-Type-Options: nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, RFC 7807 `ProblemDetail` across validation, malformed JSON, and invalid parameter errors
