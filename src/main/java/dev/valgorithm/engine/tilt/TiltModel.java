package dev.valgorithm.engine.tilt;

import dev.valgorithm.domain.MatchRecord;
import java.util.List;

/**
 * Strategy interface for causal behavioural tilt analysis over chronological match histories.
 */
public interface TiltModel {
    TiltAnalysisEngine.TiltReport analyse(List<MatchRecord> chronologicalMatches);
}
