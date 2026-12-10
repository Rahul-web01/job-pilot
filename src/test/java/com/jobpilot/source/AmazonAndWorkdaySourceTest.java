package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class AmazonAndWorkdaySourceTest {

    @Test
    void readsAmazonJobs() {
        var jobs = AmazonSource.parse(JsonMapper.builder().build().readTree("""
                {"jobs": [{"id_icims": "3012345", "title": "Software Development Engineer I", "location": "IN, TS, Hyderabad",
                  "job_path": "/en/jobs/3012345/software-development-engineer-i", "posted_date": "December  9, 2026",
                  "company_name": "Amazon Development Centre (India)", "description": "Build services.",
                  "basic_qualifications": "- Bachelor's degree in CS", "preferred_qualifications": "- Java"}]}
                """));
        assertThat(jobs).hasSize(1);
        var j = jobs.get(0);
        assertThat(j.location()).isEqualTo("Hyderabad, India");
        assertThat(j.url()).isEqualTo("https://amazon.jobs/en/jobs/3012345/software-development-engineer-i");
        assertThat(j.description()).contains("Build services.").contains("Bachelor's degree");
        assertThat(j.postedAt()).isEqualTo(Instant.parse("2026-12-09T00:00:00Z"));
    }

    @Test
    void readsWorkdayPostedDates() {
        var now = Instant.parse("2026-12-10T00:00:00Z");
        assertThat(WorkdaySource.posted("Posted Today", now)).isEqualTo(now);
        assertThat(WorkdaySource.posted("Posted Yesterday", now)).isEqualTo(now.minus(Duration.ofDays(1)));
        assertThat(WorkdaySource.posted("Posted 15 Days Ago", now)).isEqualTo(now.minus(Duration.ofDays(15)));
        assertThat(WorkdaySource.posted("Posted 30+ Days Ago", now)).isEqualTo(now.minus(Duration.ofDays(30)));
    }
}
