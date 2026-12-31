package dev.valgorithm.api;

import static org.hamcrest.Matchers.greaterThan;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ValgorithmApiIntegrationTest {

    @TempDir
    static Path tempDir;

    @DynamicPropertySource
    static void sqliteProps(DynamicPropertyRegistry registry) {
        String url = "jdbc:sqlite:" + tempDir.resolve("e2e-valgorithm.db").toAbsolutePath();
        registry.add("spring.datasource.url", () -> url);
        registry.add("valgorithm.seed", () -> "false");
    }

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void fullApiLifecycleAndRfc7807ErrorHandling() throws Exception {
        mockMvc.perform(get("/api/v1/health"))
            .andExpect(status().isOk())
            .andExpect(header().string("X-Content-Type-Options", "nosniff"))
            .andExpect(header().string("X-Frame-Options", "DENY"))
            .andExpect(header().exists("Content-Security-Policy"))
            .andExpect(jsonPath("$.status", is("UP")));

        String seedBody = objectMapper.writeValueAsString(Map.of(
            "handle", "E2EVal",
            "game", "VALORANT",
            "matchCount", 80,
            "seed", 20261231L,
            "tiltPenalty", 0.25
        ));
        mockMvc.perform(post("/api/v1/ingest/seed")
                .contentType(MediaType.APPLICATION_JSON)
                .content(seedBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ingestedMatches", is(80)))
            .andExpect(jsonPath("$.ratingSnapshotsSaved", is(160)));

        mockMvc.perform(get("/api/v1/players/E2EVal/ratings"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(160)));

        String price5v1Body = objectMapper.writeValueAsString(new ApiDtos.LivePricingRequest(
            dev.valgorithm.engine.markov.MatchMarkovEngine.Format.VALORANT_COMP,
            11, 11, 5, 1, true,
            dev.valgorithm.domain.Side.ATTACK,
            0.0, 0.5, 0.5, 0.0
        ));
        String price1v5Body = objectMapper.writeValueAsString(new ApiDtos.LivePricingRequest(
            dev.valgorithm.engine.markov.MatchMarkovEngine.Format.VALORANT_COMP,
            11, 11, 1, 5, false,
            dev.valgorithm.domain.Side.ATTACK,
            0.0, 0.5, 0.5, 0.0
        ));
        String resp5v1 = mockMvc.perform(post("/api/v1/pricing/live")
                .contentType(MediaType.APPLICATION_JSON)
                .content(price5v1Body))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.matchWinProb", greaterThan(0.5)))
            .andExpect(jsonPath("$.fairDecimalOdds", greaterThan(1.0)))
            .andReturn().getResponse().getContentAsString();
        String resp1v5 = mockMvc.perform(post("/api/v1/pricing/live")
                .contentType(MediaType.APPLICATION_JSON)
                .content(price1v5Body))
            .andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        double pMatch5v1 = objectMapper.readTree(resp5v1).get("matchWinProb").asDouble();
        double pMatch1v5 = objectMapper.readTree(resp1v5).get("matchWinProb").asDouble();
        org.junit.jupiter.api.Assertions.assertTrue(
            pMatch5v1 > pMatch1v5 + 0.15,
            "Live match probability must respond strongly to live round state (5v1=" + pMatch5v1 + ", 1v5=" + pMatch1v5 + ")"
        );

        String econBody = objectMapper.writeValueAsString(Map.of(
            "credits", 3200,
            "lossTier", 1,
            "scoreA", 6,
            "scoreB", 6,
            "remainingRoundsInHalf", 1,
            "sideA", "ATTACK",
            "skillDiffLogit", 0.0
        ));
        mockMvc.perform(post("/api/v1/economy/recommend")
                .contentType(MediaType.APPLICATION_JSON)
                .content(econBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.bestAction").exists());

        String nashBody = objectMapper.writeValueAsString(Map.of(
            "creditsA", 3000,
            "lossTierA", 1,
            "creditsB", 4000,
            "lossTierB", 0,
            "remainingRoundsInHalf", 4,
            "sideA", "ATTACK",
            "skillDiffLogit", 0.0
        ));
        mockMvc.perform(post("/api/v1/economy/nash")
                .contentType(MediaType.APPLICATION_JSON)
                .content(nashBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.primaryAction").exists())
            .andExpect(jsonPath("$.teamAMixedStrategy").isMap());

        mockMvc.perform(get("/api/v1/tilt/analysis").param("handle", "E2EVal"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.buckets", hasSize(5)))
            .andExpect(jsonPath("$.coefficients.converged", is(true)));

        mockMvc.perform(get("/api/v1/tilt/hawkes").param("handle", "E2EVal"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.hawkesCoefficients.converged", is(true)))
            .andExpect(jsonPath("$.mapPriors").isArray());

        String backtestBody = objectMapper.writeValueAsString(Map.of(
            "handle", "E2EVal",
            "game", "VALORANT",
            "seed", 99L,
            "startingBankroll", 1000.0
        ));
        mockMvc.perform(post("/api/v1/backtest/run")
                .contentType(MediaType.APPLICATION_JSON)
                .content(backtestBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(4)))
            .andExpect(jsonPath("$[0].calibration.reliabilityBins", hasSize(10)));

        // Bundled real 392-match sample loader
        mockMvc.perform(post("/api/v1/ingest/samples"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$", hasSize(2)));

        // CSV ingestion endpoint using fixture
        String r6Csv = Files.readString(Path.of("src", "test", "resources", "fixtures", "r6_sample.csv"));
        String csvBody = objectMapper.writeValueAsString(Map.of(
            "handle", "E2ER6",
            "game", "R6_SIEGE",
            "csvContent", r6Csv
        ));
        mockMvc.perform(post("/api/v1/ingest/csv")
                .contentType(MediaType.APPLICATION_JSON)
                .content(csvBody))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.ingestedMatches", is(8)));

        // RFC 7807 ProblemDetail for validation error
        mockMvc.perform(post("/api/v1/ingest/seed")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"handle\":\"\",\"game\":\"VALORANT\",\"matchCount\":1,\"seed\":1,\"tiltPenalty\":0.1}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title", is("Invalid Request")))
            .andExpect(jsonPath("$.fieldErrors").isArray());

        // RFC 7807 ProblemDetail for missing player
        mockMvc.perform(get("/api/v1/tilt/analysis").param("handle", "GhostPlayer"))
            .andExpect(status().isNotFound())
            .andExpect(jsonPath("$.title", is("Not Found")));

        // Game-scoped Hawkes tilt endpoint
        mockMvc.perform(get("/api/v1/tilt/hawkes").param("handle", "E2EVal").param("game", "VALORANT"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.hawkesCoefficients.converged", is(true)));

        // RFC 7807 ProblemDetail for malformed JSON payload & invalid enum parameter
        mockMvc.perform(post("/api/v1/pricing/live")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{bad-json"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title", is("Malformed Payload")));

        mockMvc.perform(get("/api/v1/tilt/hawkes").param("handle", "E2EVal").param("game", "INVALID_GAME"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.title", is("Invalid Query Parameter")));
    }
}
