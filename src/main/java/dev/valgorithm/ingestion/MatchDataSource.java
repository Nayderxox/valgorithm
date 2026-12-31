package dev.valgorithm.ingestion;

import dev.valgorithm.domain.MatchRecord;
import java.util.List;

public interface MatchDataSource {
    List<MatchRecord> load(String playerHandle);
}
