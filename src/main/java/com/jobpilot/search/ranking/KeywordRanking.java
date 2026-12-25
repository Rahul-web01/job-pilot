package com.jobpilot.search.ranking;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import org.springframework.stereotype.Component;

/** The matcher's rule-based score (title, skills with synonyms, location, experience), scaled to 0..1. */
@Component
public class KeywordRanking implements RankingStrategy {
    @Override
    public String name() {
        return "keyword";
    }

    @Override
    public double score(Job job, Profile profile) {
        return Math.max(0, Math.min(100, job.getScore())) / 100.0;
    }
}
