package dev.valgorithm.service;

import dev.valgorithm.domain.GameTitle;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * Optional deterministic seed runner triggered by {@code --valgorithm.seed=true}.
 */
@Component
@ConditionalOnProperty(name = "valgorithm.seed", havingValue = "true")
public class ValgorithmSeedRunner implements ApplicationRunner {

    private final ValgorithmService service;
    private final int seedMatches;
    private final long seedKey;

    public ValgorithmSeedRunner(
        ValgorithmService service,
        @Value("${valgorithm.seed-matches:160}") int seedMatches,
        @Value("${valgorithm.seed-key:20261231}") long seedKey
    ) {
        this.service = service;
        this.seedMatches = seedMatches;
        this.seedKey = seedKey;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (service.countMatches() == 0) {
            service.ingestSeed("DemoVal", GameTitle.VALORANT, seedMatches, seedKey, 0.22);
            service.ingestSeed("DemoR6", GameTitle.R6_SIEGE, Math.max(40, seedMatches / 2), seedKey + 1L, 0.18);
        }
    }
}
