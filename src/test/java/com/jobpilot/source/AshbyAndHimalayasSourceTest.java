package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class AshbyAndHimalayasSourceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Test
    void readsAshbyBoard() {
        var root = JSON.readTree("""
                {"jobs": [
                  {"id": "a1", "title": "Backend Engineer - API Team", "location": "Bengaluru",
                   "secondaryLocations": [{"location": "Delhi"}], "isListed": true, "isRemote": false,
                   "address": {"postalAddress": {"addressCountry": "India"}},
                   "jobUrl": "https://jobs.ashbyhq.com/sarvam/a1", "descriptionPlain": "Build APIs in Python",
                   "publishedAt": "2026-11-20T10:00:00.000+00:00"},
                  {"id": "a2", "title": "Hidden role", "isListed": false, "jobUrl": "x"}
                ]}
                """);

        var jobs = AshbySource.parse(root, "sarvam");

        assertThat(jobs).hasSize(1);
        var j = jobs.get(0);
        assertThat(j.externalKey()).isEqualTo("ashby:a1");
        assertThat(j.company()).isEqualTo("Sarvam");
        assertThat(j.board()).isEqualTo("sarvam");
        assertThat(j.location()).isEqualTo("Bengaluru, India; Delhi");
        assertThat(j.url()).isEqualTo("https://jobs.ashbyhq.com/sarvam/a1");
        assertThat(j.description()).isEqualTo("Build APIs in Python");
        assertThat(j.postedAt()).isNotNull();
    }

    @Test
    void readsHimalayasSearchPage() {
        var root = JSON.readTree("""
                {"jobs": [
                  {"guid": "h1", "title": "Software Engineering Intern", "companyName": "Atlassian", "companySlug": "atlassian",
                   "locationRestrictions": ["India"], "seniority": ["Entry-level"], "description": "<p>Work on <b>Jira</b></p>",
                   "applicationLink": "https://himalayas.app/companies/atlassian/jobs/intern", "pubDate": 1795107711},
                  {"guid": "h2", "title": "Software Engineer", "companyName": "Canonical", "locationRestrictions": [],
                   "seniority": [], "description": "", "applicationLink": "https://example.com", "pubDate": 1795111592}
                ]}
                """);

        var jobs = HimalayasSource.parse(root);

        assertThat(jobs).hasSize(2);
        var j = jobs.get(0);
        assertThat(j.externalKey()).isEqualTo("himalayas:h1");
        assertThat(j.company()).isEqualTo("Atlassian");
        assertThat(j.location()).isEqualTo("Remote (India)");
        assertThat(j.description()).startsWith("Seniority: Entry-level").contains("Work on Jira").doesNotContain("<");
        assertThat(jobs.get(1).location()).isEqualTo("Remote (Worldwide)");
    }

    @Test
    void namesAshbyCompaniesFromTheBoard() {
        assertThat(AshbySource.company("sarvam")).isEqualTo("Sarvam");
        assertThat(AshbySource.company("eleven-labs")).isEqualTo("Eleven Labs");
    }
}
