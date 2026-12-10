package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class RecruiteeAndBreezySourceTest {

    @Test
    void readsRecruiteeOffers() {
        var jobs = RecruiteeSource.parse(JsonMapper.builder().build().readTree("""
                {"offers": [{"id": 7, "title": "Backend Intern", "city": "Pune", "country": "India", "remote": false,
                  "careers_url": "https://acme.recruitee.com/o/backend-intern", "company_name": "Acme",
                  "description": "<p>Java and Spring</p>", "requirements": "<p>0-1 years</p>",
                  "published_at": "2026-12-09 10:27:30 UTC"}]}
                """), "acme");
        assertThat(jobs).hasSize(1);
        var j = jobs.get(0);
        assertThat(j.source()).isEqualTo("recruitee");
        assertThat(j.company()).isEqualTo("Acme");
        assertThat(j.location()).isEqualTo("Pune, India");
        assertThat(j.description()).contains("Java and Spring").contains("0-1 years");
        assertThat(j.postedAt()).isEqualTo(java.time.Instant.parse("2026-12-09T10:27:30Z"));
    }

    @Test
    void readsBreezyJobs() {
        var jobs = BreezySource.parse(JsonMapper.builder().build().readTree("""
                [{"id": "abc", "name": "Junior Java Developer", "url": "https://acme.breezy.hr/p/abc-junior-java",
                  "published_date": "2026-11-25T21:35:23.279Z", "company": {"name": "Acme"},
                  "location": {"name": "Hyderabad", "country": {"name": "India"}, "is_remote": false}},
                 {"id": "def", "name": "Support VA", "url": "https://acme.breezy.hr/p/def",
                  "location": {"name": "Worldwide", "country": {"name": "Worldwide"}, "is_remote": true}}]
                """), "acme");
        assertThat(jobs).hasSize(2);
        assertThat(jobs.get(0).location()).isEqualTo("Hyderabad, India");
        assertThat(jobs.get(0).company()).isEqualTo("Acme");
        assertThat(jobs.get(1).location()).isEqualTo("Remote (Worldwide)");
    }
}
