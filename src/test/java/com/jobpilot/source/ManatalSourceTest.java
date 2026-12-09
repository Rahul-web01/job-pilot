package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class ManatalSourceTest {

    private static final String PAGE = """
            {"count": 2, "next": null, "results": [
              {"id": 3064467, "hash": "5WVRX8VR", "position_name": "Full Stack Web Developer Intern (Remote)",
               "description": "<p>Build <b>web apps</b></p>", "country": "United States", "city": "Morgantown",
               "location_display": "Morgantown, West Virginia, United States"},
              {"id": 3064468, "hash": "QW86X5V6", "position_name": " Java Developer ", "description": "",
               "country": "India", "city": "Pune", "location_display": "Pune, Maharashtra, India"},
              {"id": 3064469, "position_name": "No hash, so no link"}
            ]}
            """;

    @Test
    void readsJobsFromACareerPage() {
        var jobs = ManatalSource.parse(JsonMapper.builder().build().readTree(PAGE), "internshiphub", "InternshipHub");

        assertThat(jobs).hasSize(2);
        var intern = jobs.get(0);
        assertThat(intern.source()).isEqualTo("manatal");
        assertThat(intern.sourceId()).isEqualTo("internshiphub/5WVRX8VR");
        assertThat(intern.board()).isEqualTo("internshiphub");
        assertThat(intern.company()).isEqualTo("InternshipHub");
        assertThat(intern.url()).isEqualTo("https://www.careers-page.com/internshiphub/job/5WVRX8VR");
        assertThat(intern.description()).contains("Build").contains("web apps");
        // a remote job posted with a US address is remote in the US (US job boards also use Manatal)
        assertThat(intern.location()).isEqualTo("Remote (United States)");

        var java = jobs.get(1);
        assertThat(java.title()).isEqualTo("Java Developer");
        assertThat(java.location()).isEqualTo("Pune, Maharashtra, India");
    }

    @Test
    void namesACompanyFromItsPageName() {
        assertThat(ManatalSource.prettySlug("abacus-consulting-3")).isEqualTo("Abacus Consulting");
        assertThat(ManatalSource.prettySlug("zyoin-jobs")).isEqualTo("Zyoin Jobs");
    }

    @Test
    void datesAJobByHowFarItsNumberIsBehindTheNewest() {
        var now = java.time.Instant.parse("2026-12-09T00:00:00Z");
        // the newest job: posted about now
        assertThat(ManatalSource.estimatePosted(4_200_000, 4_200_000, now)).isEqualTo(now);
        // 100,000 numbers behind: about a month old
        assertThat(java.time.Duration.between(ManatalSource.estimatePosted(4_100_000, 4_200_000, now), now).toDays()).isBetween(29L, 31L);
        // a number from 2024: well over a year old
        assertThat(java.time.Duration.between(ManatalSource.estimatePosted(1_500_000, 4_200_000, now), now).toDays()).isGreaterThan(700);
    }
}
