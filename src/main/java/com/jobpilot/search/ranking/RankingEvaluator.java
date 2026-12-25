package com.jobpilot.search.ranking;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.function.ToDoubleFunction;

/** Offline evaluation of a ranking against jobs you labelled good or bad by hand. */
public final class RankingEvaluator {

    private RankingEvaluator() {
    }

    /** Share of the top k jobs (by score) that you labelled good. Only labelled jobs take part. */
    public static <T> double precisionAtK(List<T> labelled, Map<T, Boolean> good, ToDoubleFunction<T> score, int k) {
        List<T> top = labelled.stream().sorted(Comparator.comparingDouble(score).reversed()).limit(k).toList();
        if (top.isEmpty()) {
            return 0;
        }
        return top.stream().filter(t -> Boolean.TRUE.equals(good.get(t))).count() / (double) top.size();
    }
}
