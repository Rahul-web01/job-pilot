package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

class SkillGapServiceTest {

    private static Job job(String description) {
        Job j = new Job();
        j.setTitle("Software Engineer");
        j.setDescription(description);
        return j;
    }

    @Test
    void gapsAreSkillsManyJobsAskThatYouDontShow() {
        Profile p = new Profile();
        p.setSkills("Java");
        var r = SkillGapService.report(List.of(job("Java, Docker, Kafka"), job("Java and Docker"), job("Docker, Java"), job("Kafka")), p);
        assertThat(r.jobsRead()).isEqualTo(4);
        assertThat(r.gaps()).extracting(SkillGapService.Demand::skill).containsExactly("Docker", "Kafka");
        assertThat(r.gaps().get(0).jobs()).isEqualTo(3);
        assertThat(r.strengths()).extracting(SkillGapService.Demand::skill).containsExactly("Java");
    }
}
