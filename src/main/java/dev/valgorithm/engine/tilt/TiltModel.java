package dev.valgorithm.engine.tilt;

import dev.valgorithm.domain.MatchRecord;
import java.util.List;

// L7-HOOK: HIERARCHICAL_TILT
public interface TiltModel {
    TiltAnalysisEngine.TiltReport analyse(List<MatchRecord> chronologicalMatches);
}
