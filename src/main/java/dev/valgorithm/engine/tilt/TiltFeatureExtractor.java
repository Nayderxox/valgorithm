package dev.valgorithm.engine.tilt;

import dev.valgorithm.domain.MatchRecord;
import dev.valgorithm.domain.MatchResult;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts strictly causal pre-match tilt features from a chronologically ordered match list.
 */
public final class TiltFeatureExtractor {

    public record MatchFeature(
        String matchId,
        double skillDiff,
        int priorLossStreak,
        double kdDelta,
        int won
    ) {
    }

    private TiltFeatureExtractor() {
    }

    public static List<MatchFeature> extract(List<MatchRecord> chronologicalMatches) {
        List<MatchFeature> features = new ArrayList<>();
        int priorLossStreak = 0;
        double rollingKdSum = 0.0;
        int rollingKdCount = 0;
        double emaWinRate = 0.5;

        for (MatchRecord match : chronologicalMatches) {
            MatchResult result = match.stats().result();
            if (result != MatchResult.WIN && result != MatchResult.LOSS) {
                continue;
            }
            double baselineKd = rollingKdCount == 0 ? 1.0 : rollingKdSum / rollingKdCount;
            double skillDiff = (emaWinRate - 0.5) * 2.0;
            int won = result == MatchResult.WIN ? 1 : 0;

            features.add(new MatchFeature(
                match.matchId(),
                skillDiff,
                priorLossStreak,
                baselineKd - 1.0,
                won
            ));

            // Update state strictly AFTER recording the pre-match feature vector.
            priorLossStreak = won == 1 ? 0 : priorLossStreak + 1;
            if (match.stats().kdRatio() != null) {
                rollingKdSum += match.stats().kdRatio();
                rollingKdCount++;
            }
            emaWinRate = 0.85 * emaWinRate + 0.15 * won;
        }
        return features;
    }
}
