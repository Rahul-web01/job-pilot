package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class BigEmployersTest {

    @Test
    void readsGoogleJobPage() {
        String html = "<html><head><title>API Management Engineer — Google Careers</title></head><body><script>x</script>"
                + "<p>Note: you can pick Pune, Maharashtra, India; Bengaluru, Karnataka, India</p>"
                + "<h3>Minimum qualifications:</h3><ul><li>Bachelor's degree in Computer Science.</li></ul>"
                + "<p>Information collected and processed as part of your Google Careers profile</p></body></html>";
        var p = GoogleCareersSource.parse("1378", "https://www.google.com/about/careers/applications/jobs/results/1378-x", html);
        assertThat(p.title()).isEqualTo("API Management Engineer");
        assertThat(p.company()).isEqualTo("Google");
        assertThat(p.location()).contains("Pune, Maharashtra, India").contains("Bengaluru, Karnataka, India");
        assertThat(p.description()).startsWith("Minimum qualifications").doesNotContain("Information collected");
    }

    @Test
    void readsDeloitteJobPage() {
        String html = "<html><head><title>Services Specialist, IT Services: ITAM- Pune -  - 379291</title></head><body>"
                + "<p>Supports the IT asset lifecycle.</p><h3>Qualifications</h3><p>B. Tech, BE &amp; Engineering Graduates</p></body></html>";
        var p = DeloitteSource.parse("379291", "https://usijobs.deloitte.com/x/379291", html);
        assertThat(p.title()).isEqualTo("Services Specialist, IT Services: ITAM- Pune");
        assertThat(p.location()).isEqualTo("Pune, India");
        assertThat(p.description()).contains("Engineering Graduates");
    }

    @Test
    void datesAndPlaces() {
        assertThat(OracleRecruitingSource.posted("2026-12-28")).hasToString("2026-12-28T00:00:00Z");
        assertThat(BigEmployers.inIndia("Hyderabad, Telangana, India")).isTrue();
        assertThat(BigEmployers.inIndia("Cambridge, US")).isFalse();
    }

    @Test
    void readsInfosysJobsAndKeepsFresherOnes() throws Exception {
        var j = new tools.jackson.databind.ObjectMapper().readTree("{\"postingTitle\":\"Test Automation Engineer\",\"roleDesignation\":\"Technology Analyst\",\"referenceCode\":\"INFSYS-EXTERNAL-1\","
                + "\"sourceId\":\"1\",\"location\":\"PUNE   \",\"minExperienceLevel\":\"0\",\"maxExperienceLevel\":\"2\","
                + "\"technicalRequirement\":\"Playwright, Java\",\"createdOn\":\"2026-12-29T13:19:55\"}");
        var p = InfosysSource.toPosting(j);
        assertThat(p.title()).isEqualTo("Test Automation Engineer (Technology Analyst)");
        assertThat(p.location()).isEqualTo("Pune, India");
        assertThat(p.url()).isEqualTo("https://career.infosys.com/jobdesc?jobReferenceCode=INFSYS-EXTERNAL-1&sourceId=1");
        assertThat(p.description()).contains("Playwright").contains("Experience: 0-2 years.");
        assertThat(InfosysSource.fresher(j)).isTrue();
    }

    @Test
    void readsAppleSearchPage() {
        String html = "<script>window.__staticRouterHydrationData = JSON.parse(\"{\\\"loaderData\\\":{\\\"search\\\":{\\\"searchResults\\\":[{"
                + "\\\"positionId\\\":\\\"200314122\\\",\\\"postingTitle\\\":\\\"IN-Software Engineer\\\",\\\"transformedPostingTitle\\\":\\\"in-software-engineer\\\","
                + "\\\"jobSummary\\\":\\\"Build iOS tools.\\\",\\\"postDateInGMT\\\":\\\"2026-12-30T19:28:18Z\\\",\\\"team\\\":{\\\"teamCode\\\":\\\"SFTWR\\\"},"
                + "\\\"locations\\\":[{\\\"name\\\":\\\"Hyderabad\\\"}]}]}}}\");</script>";
        var jobs = AppleSource.parse(html);
        assertThat(jobs).hasSize(1);
        assertThat(jobs.get(0).title()).isEqualTo("Software Engineer");
        assertThat(jobs.get(0).location()).isEqualTo("Hyderabad, India");
        assertThat(jobs.get(0).url()).isEqualTo("https://jobs.apple.com/en-in/details/200314122/in-software-engineer?team=SFTWR");
    }

    @Test
    void readsGoldmanSachsRolesInIndiaOnly() throws Exception {
        var m = new tools.jackson.databind.ObjectMapper();
        var india = m.readTree("{\"jobTitle\":\"Engineering  -  Analyst - Software Engineering\",\"externalSource\":{\"sourceId\":\"188637\"},"
                + "\"descriptionHtml\":\"<p>Build systems.</p>\",\"startDate\":\"2026-12-22T10:49:30Z\",\"locations\":[{\"country\":\"India\",\"city\":\"Bengaluru\"}]}");
        var p = GoldmanSachsSource.toPosting(india);
        assertThat(p.title()).isEqualTo("Engineering - Analyst - Software Engineering");
        assertThat(p.location()).isEqualTo("Bengaluru, India");
        assertThat(p.url()).isEqualTo("https://higher.gs.com/roles/188637");
        assertThat(p.description()).isEqualTo("Build systems.");
        assertThat(GoldmanSachsSource.toPosting(m.readTree("{\"jobTitle\":\"x\",\"externalSource\":{\"sourceId\":\"1\"},"
                + "\"locations\":[{\"country\":\"United Kingdom\",\"city\":\"London\"}]}"))).isNull();
    }
}
