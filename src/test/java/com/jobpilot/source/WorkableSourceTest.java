package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.json.JsonMapper;

class WorkableSourceTest {

    private static final String PAGE = """
            {"totalSize": 2, "nextPageToken": "abc", "jobs": [
              {"id": "job-1", "title": "Full Stack Developer Intern",
               "description": "<p>Build <b>APIs</b></p>", "requirementsSection": "<ul><li>Node.js</li></ul>",
               "url": "https://jobs.workable.com/view/xyz/full-stack-intern",
               "locations": ["Bengaluru, Karnataka, India"], "location": {"city": "Bengaluru", "countryName": "India"},
               "created": "2026-11-30T05:04:51.316Z", "company": {"title": "Richpanel"}},
              {"id": "job-2", "title": "Frontend Engineer", "description": "", "url": "https://jobs.workable.com/view/abc",
               "locations": ["TELECOMMUTE"], "location": {"countryName": "India"},
               "created": "2026-11-29T00:00:00Z", "company": {"title": "Huzzle"}}
            ]}
            """;

    @Test
    void readsJobsFromASearchPage() {
        var jobs = WorkableSource.parse(JsonMapper.builder().build().readTree(PAGE));

        assertThat(jobs).hasSize(2);
        var first = jobs.get(0);
        assertThat(first.source()).isEqualTo("workable");
        assertThat(first.externalKey()).isEqualTo("workable:job-1");
        assertThat(first.company()).isEqualTo("Richpanel");
        assertThat(first.title()).isEqualTo("Full Stack Developer Intern");
        assertThat(first.location()).isEqualTo("Bengaluru, Karnataka, India");
        assertThat(first.url()).isEqualTo("https://jobs.workable.com/view/xyz/full-stack-intern");
        assertThat(first.description()).contains("Build APIs").contains("Node.js").doesNotContain("<");
        assertThat(jobs.get(1).location()).isEqualTo("Remote (India)");
    }
}
