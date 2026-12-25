package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobpilot.search.ranking.RankingEvaluator;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RankingEvaluatorTest {
    @Test
    void precisionAtKCountsGoodJobsAmongTheTopScored() {
        List<String> jobs = List.of("a", "b", "c", "d");
        Map<String, Boolean> good = Map.of("a", true, "b", false, "c", true, "d", false);
        Map<String, Double> score = Map.of("a", 0.9, "b", 0.8, "c", 0.1, "d", 0.2);
        assertThat(RankingEvaluator.precisionAtK(jobs, good, score::get, 2)).isEqualTo(0.5);
        assertThat(RankingEvaluator.precisionAtK(jobs, good, j -> j.equals("c") || j.equals("a") ? 1 : 0, 2)).isEqualTo(1.0);
    }
}
