package com.sentinelapi.ai;

import java.time.LocalDate;
import java.util.List;

public interface ChangeAnalyzer {

    ChangeAnalysis analyze(String sourceName, String previousText, String currentText);

    default List<ChangeAnalysis> analyzeJobMatches(
            String sourceName,
            String filterCriteria,
            int maxAgeDays,
            LocalDate today,
            String previousText,
            String currentText) {
        ChangeAnalysis single = analyze(sourceName, previousText, currentText);
        return single != null && single.relevant() ? List.of(single) : List.of();
    }
}
