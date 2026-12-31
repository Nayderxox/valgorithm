# Handoff & L7 Audit Log — Valgorithm

Valgorithm (`dev.valgorithm:valgorithm:0.1.0`) is built, L7-audited, warning-free, and passing all Maven quality gates on **Java 21.0.12.1**, **Spring Boot 3.5.5**, and **embedded SQLite (zero Docker)** with a native **PostgreSQL** migration track ready under `db/migration-postgres/`.

---

## 1. Verified Gate Results (Post-L7 Pass — `mvn -B clean verify`)

| Gate | Tool / Version | Result |
| :--- | :--- | :--- |
| Enforcer | `maven-enforcer-plugin:3.5.0` | PASS (Java 21+, Maven 3.9+) |
| Compiler | `maven-compiler-plugin` (`-Xlint:all,-processing -Werror -parameters`) | PASS (36 main + 10 test sources) |
| Checkstyle | `maven-checkstyle-plugin:3.6.0` + Checkstyle `10.21.1` (exact Hive `config/checkstyle.xml`) | **0 violations** |
| SpotBugs | `spotbugs-maven-plugin:4.9.8.5` (`Max` / `Medium`, minimal Spring DI filter) | **0 bugs, 0 errors** |
| Tests | Surefire `3.5.3` + JUnit 5 + MockMvc + `@TempDir` SQLite | **22 / 22 passed, 0 skipped** |
| Frontend JS | `node --check src/main/resources/static/app.js` | **PASS** |
| Hexagonal Boundary | `ArchitectureBoundaryTest` | **0 Spring / `java.sql` / `javax.sql` imports** in `domain.*` or `engine.*` |

### Verified JaCoCo Instruction Coverage (`target/site/jacoco/jacoco.xml`)

| Scope | Covered / Total Instructions | Ratio | Gate |
| :--- | :---: | :---: | :---: |
| **Bundle (`valgorithm`)** | `7928 / 8335` | **95.12%** | `>= 60%` |
| `dev.valgorithm.engine.economy` | `743 / 748` | **99.33%** | `>= 70%` |
| `dev.valgorithm.api` | `278 / 280` | **99.29%** | — |
| `dev.valgorithm.domain` | `342 / 348` | **98.28%** | — |
| `dev.valgorithm.ingestion` | `1528 / 1568` | **97.45%** | — |
| `dev.valgorithm.engine.rating` | `491 / 506` | **97.04%** | `>= 70%` |
| `dev.valgorithm.engine.tilt` | `1059 / 1093` | **96.89%** | `>= 70%` |
| `dev.valgorithm.engine.pricing` | `963 / 1005` | **95.82%** | `>= 70%` |
| `dev.valgorithm.persistence` | `985 / 1041` | **94.62%** | — |
| `dev.valgorithm.engine.markov` | `977 / 1095` | **89.22%** | `>= 70%` |

---

## 2. L7 Audit Fixes Applied & Verified
1. **Exact Attacker–Defender Post-Plant Symmetry (`RoundMarkovEngine`):** Fixed inverted dead-defender post-plant terminal state (`0.80` -> `0.0`) and asymmetric post-plant duel modifiers; verified `P_att(a, b) + P_def(b, a) == 1.0` (`±1e-12`) across all 72 states.
2. **Exact Multi-Format & Active Overtime (`MatchMarkovEngine`):** Fixed `VALORANT_COMP` active OT (`13-12`, `14-13` match point with zero AIOOBE), `VALORANT_SWIFTPLAY` sudden-death `4-4`, and `R6_RANKED` First-to-5 alternating OT; added monotone bisection `invertMatchProbToRoundProb()`.
3. **Live Round Conditioning (`ValgorithmService.priceLive`):** Conditioned `matchWinProb` on live round probability via law of total probability and inferred half-accurate `startsOnAttack`; verified `5v1` vs `1v5` response in MockMvc e2e test.
4. **Calibrated Causal Walk-Forward Backtester (`WalkForwardBacktester`):** Fixed match-vs-round probability scale distortion via `invertMatchProbToRoundProb`, inferred true match format per record, and replaced hardcoded streak penalty with strictly causal online `LogisticRegressionIrls` fitting (verified bit-identical zero lookahead).
5. **True Bounded 4D Bellman Economy DP (`EconomyDpOptimiser`):** Replaced additive horizon hack (which could exceed `1.0`) with exact `(r, winsSoFar, creditBucket, lossTier)` state tracking anchored to `MatchMarkovEngine` in `[0, 1]`, with precomputed `pWinTable` running well under `< 25 ms`.
6. **PostgreSQL DDL & Repository Hardening:** Added native PostgreSQL `db/migration-postgres/V1__init_schema.sql` (`BIGINT GENERATED ALWAYS AS IDENTITY`) + shared `db/migration-views/V2__analytical_views.sql`, scoped player uniqueness to `UNIQUE (handle, game)`, fixed duplicate insert counting in `saveMatches()`, and added null-safe JDBC `Number` conversion.

---

## 3. Remaining `// L7-HOOK` Extension Points
1. **`src/main/java/dev/valgorithm/engine/economy/OpponentEconomyPolicy.java:5`** — `// L7-HOOK: NASH_ECONOMY_DP` (upgrade static opponent buy factor to a 2-player zero-sum Nash/fictitious-play solver).
2. **`src/main/java/dev/valgorithm/engine/tilt/TiltModel.java:6`** — `// L7-HOOK: HIERARCHICAL_TILT` (upgrade pooled IRLS to hierarchical partial pooling / time-decaying Hawkes process across maps and modes).
