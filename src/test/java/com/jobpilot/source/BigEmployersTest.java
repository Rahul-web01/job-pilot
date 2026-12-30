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
}
