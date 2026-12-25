package com.jobpilot.search.ranking;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import org.springframework.stereotype.Component;

/** Half rules (hard requirements like level and place), half meaning (resume-to-job similarity). */
@Component
public class HybridRanking implements RankingStrategy {

    static final double KEYWORD_WEIGHT = 0.5;
    private final KeywordRanking keyword;
    private final EmbeddingRanking embedding;

    public HybridRanking(KeywordRanking keyword, EmbeddingRanking embedding) {
        this.keyword = keyword;
        this.embedding = embedding;
    }

    @Override
    public String name() {
        return "hybrid";
    }

    @Override
    public double score(Job job, Profile profile) {
        return KEYWORD_WEIGHT * keyword.score(job, profile) + (1 - KEYWORD_WEIGHT) * embedding.score(job, profile);
    }
}
