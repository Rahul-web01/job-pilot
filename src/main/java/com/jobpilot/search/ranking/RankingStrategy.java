package com.jobpilot.search.ranking;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

/** One way of scoring how well a job fits you, 0.0 (no fit) to 1.0 (perfect). Strategies are compared with {@link RankingEvaluator}. */
public interface RankingStrategy {
    String name();

    double score(Job job, Profile profile);
}
