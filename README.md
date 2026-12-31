# Valgorithm

[![CI](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml/badge.svg)](https://github.com/Nayderxox/valgorithm/actions/workflows/ci.yml)
[![Java 21+](https://img.shields.io/badge/java-21%2B-orange.svg)](https://adoptium.net/)
[![Spring Boot 3.5.5](https://img.shields.io/badge/spring%20boot-3.5.5-6DB33F.svg)](https://spring.io/projects/spring-boot)
[![Zero Docker](https://img.shields.io/badge/database-SQLite%20embedded%20(zero%20Docker)-003B57.svg)](src/main/resources/application.yml)

**Competitive Esports Match Predictor, Economy DP Optimiser & Live Pricing Engine** built with Java 21, Spring Boot 3.5.5, and relational SQL (embedded SQLite by default; optional PostgreSQL profile).

---

## Architecture

```mermaid
flowchart LR
    UI["Vanilla Dark Dashboard\nsrc/main/resources/static/"] --> API["REST API (/api/v1)\nValgorithmController\nRFC 7807 ProblemDetail"]
    API --> SVC["ValgorithmService\n& ValgorithmSeedRunner"]
    SVC --> ING["Ingestion Layer\nR6TrackerCsvParser\nValorantTrackerCsvParser\nSyntheticMatchGenerator"]
    SVC --> ENG["Pure Java 21 Engines\n(Zero Spring / Zero SQL)\nElo · Glicko-2 · Round/Match Markov\nTilt IRLS · Economy DP · Kelly · Backtester"]
    SVC --> REPO["ValgorithmRepository\nSpring JdbcClient (No JPA / No SELECT *)"]
    REPO --> DB["Relational SQL\nSQLite (default, zero Docker)\nPostgreSQL (profile: postgres)\nFlyway V1/V2 + Window Views"]
```

### Hexagonal Boundary
`dev.valgorithm.domain.*` and `dev.valgorithm.engine.*` have **zero** Spring and **zero** `java.sql` / `javax.sql` imports, enforced automatically by `ArchitectureBoundaryTest`.

---

## Quick Start (Zero Docker)

```powershell
# Verify all build gates (Enforcer, -Werror, Checkstyle, SpotBugs, JaCoCo, JUnit)
mvn -B clean verify

# Validate vanilla frontend JS syntax
node --check src/main/resources/static/app.js

# Run locally with deterministic seeded matches on port 8080
mvn spring-boot:run -Dspring-boot.run.arguments="--valgorithm.seed=true"
```

Open `http://localhost:8080` for the dark dashboard.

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
| `POST` | `/api/v1/ingest/csv` | Ingest R6 or Valorant tracker CSV exports (handles dirty rows, Rollbacks, OT) |
| `POST` | `/api/v1/ingest/seed` | Generate deterministic seeded synthetic matches with planted tilt |
| `GET` | `/api/v1/players/{handle}/ratings` | Elo & Glicko-2 rating snapshot history |
| `POST` | `/api/v1/pricing/live` | Exact Round & Match Markov probabilities + fair decimal odds |
| `POST` | `/api/v1/economy/recommend` | Half-horizon Bellman DP buy recommendation (`ECO`..`FULL_BUY`) |
| `GET` | `/api/v1/tilt/analysis?handle=...` | Streak buckets (`0,1,2,3,4+`), Wilson 95% CIs, z-test, IRLS coefficients |
| `POST` | `/api/v1/backtest/run` | Walk-forward comparison: `RAW_ELO` vs `GLICKO2_MARKOV_TILT` vs `MARKET_IMPLIED` |

---

## Build Gates
- **Maven Enforcer `3.5.0`:** Java 21+, Maven 3.9+
- **Compiler:** `-Xlint:all,-processing -Werror -parameters`
- **Checkstyle `3.6.0` (Checkstyle `10.21.1`):** exact `config/checkstyle.xml` from Hive
- **SpotBugs `4.9.8.5`:** `Max` effort, `Medium` threshold, minimal `config/spotbugs-exclude.xml`
- **JaCoCo `0.8.12`:** `>= 70%` instruction coverage on `dev.valgorithm.engine.*`, `>= 60%` bundle

See [HANDOFF_TO_L7.md](HANDOFF_TO_L7.md) for verified coverage/backtest numbers and `// L7-HOOK` extension points.
