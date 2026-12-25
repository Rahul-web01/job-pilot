package com.jobpilot.search.ranking;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import org.springframework.stereotype.Component;

/** Semantic similarity between your resume and the job (cosine of local embeddings), so "Spring Boot" ~ "Java backend". */
@Component
public class EmbeddingRanking implements RankingStrategy {

    private final EmbeddingClient embeddings;

    public EmbeddingRanking(EmbeddingClient embeddings) {
        this.embeddings = embeddings;
    }

    @Override
    public String name() {
        return "embedding";
    }

    @Override
    public double score(Job job, Profile profile) {
        String resume = profile.getResumeText() != null ? profile.getResumeText()
                : String.join(", ", Profile.lines(profile.getSkills()));
        String jobText = job.getTitle() + "\n" + (job.getDescription() == null ? "" : job.getDescription());
        // nomic-embed-text expects task prefixes
        double cos = EmbeddingClient.cosine(embeddings.embed("search_query: " + resume), embeddings.embed("search_document: " + jobText));
        return Math.max(0, Math.min(1, (cos - 0.3) / 0.5)); // typical cosines sit between 0.3 and 0.8
    }
}
