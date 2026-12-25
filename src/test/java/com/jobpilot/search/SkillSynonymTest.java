package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SkillSynonymTest {
    @Test
    void synonymsCountAsTheSameSkill() {
        assertThat(JobMatcher.skillMentioned("we use springboot and postgres", "spring boot")).isTrue();
        assertThat(JobMatcher.skillMentioned("experience with k8s", "kubernetes")).isTrue();
        assertThat(JobMatcher.skillMentioned("strong java skills", "kubernetes")).isFalse();
    }
}
