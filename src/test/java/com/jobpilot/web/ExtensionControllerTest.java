package com.jobpilot.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ExtensionControllerTest {

    @Test
    void recognisesTheSameApplicationPage() {
        assertThat(ExtensionController.samePage("https://apply.workable.com/acme/j/ABC123/apply/",
                "https://apply.workable.com/acme/j/ABC123?utm_source=x")).isTrue();
        assertThat(ExtensionController.samePage("https://jobs.lever.co/acme/123/apply", "https://jobs.lever.co/acme/123")).isTrue();
        assertThat(ExtensionController.samePage("https://jobs.lever.co/acme/123", "https://jobs.lever.co/acme/456")).isFalse();
        assertThat(ExtensionController.samePage("", "https://jobs.lever.co/acme/456")).isFalse();
    }

    @org.junit.jupiter.api.Test
    void appliedMessageKeepsWhatTheSiteSaid() {
        String m = ExtensionController.appliedMessage(java.time.LocalDateTime.of(2026, 12, 7, 1, 30, 12),
                new ExtensionController.Confirmation("  Thank you for applying!\n We'll be in touch ", "https://x.test/thanks"));
        org.assertj.core.api.Assertions.assertThat(m)
                .isEqualTo("Submitted by the extension on 2026-12-07 at 01:30. The site said: \"Thank you for applying! We'll be in touch\" (https://x.test/thanks). A screenshot is in data/ext-shots.");
    }

    @org.junit.jupiter.api.Test
    void theSamePostingFromTwoSourcesIsOneJob() {
        com.jobpilot.job.Job a = new com.jobpilot.job.Job();
        a.setCompany("Internshiphub");
        a.setTitle("Full Stack Web Developer Intern (Remote)");
        com.jobpilot.job.Job b = new com.jobpilot.job.Job();
        b.setCompany("Internshiphub");
        b.setTitle("Full Stack Web Developer Intern");
        com.jobpilot.job.Job c = new com.jobpilot.job.Job();
        c.setCompany("Internshiphub");
        c.setTitle("Web Developer Intern");
        org.assertj.core.api.Assertions.assertThat(ExtensionController.sameJobKey(a)).isEqualTo(ExtensionController.sameJobKey(b));
        org.assertj.core.api.Assertions.assertThat(ExtensionController.sameJobKey(a)).isNotEqualTo(ExtensionController.sameJobKey(c));
    }

    @org.junit.jupiter.api.Test
    void nearlyTheSameTitleAtOneCompanyIsOneJob() {
        org.assertj.core.api.Assertions.assertThat(ExtensionController.sameJobKey(job("Supersourcing", ".Net + Angular (Full Stack)")))
                .isEqualTo(ExtensionController.sameJobKey(job("Supersourcing", ".net + Angular (Full stack Dev)")));
        org.assertj.core.api.Assertions.assertThat(ExtensionController.sameJobKey(job("People's Growth", "Java Developer (CouchBase)")))
                .isNotEqualTo(ExtensionController.sameJobKey(job("People's Growth", "Java Developer")));
    }

    private static com.jobpilot.job.Job job(String company, String title) {
        com.jobpilot.job.Job j = new com.jobpilot.job.Job();
        j.setCompany(company);
        j.setTitle(title);
        return j;
    }

    @org.junit.jupiter.api.Test
    void onlyRecentPostingsCount() {
        var p = new com.jobpilot.profile.Profile();
        org.assertj.core.api.Assertions.assertThat(p.getMaxJobAgeDaysOrDefault()).isEqualTo(45);
        org.assertj.core.api.Assertions.assertThat(p.tooOld(java.time.Instant.now().minus(java.time.Duration.ofDays(60)))).isTrue();
        org.assertj.core.api.Assertions.assertThat(p.tooOld(java.time.Instant.now().minus(java.time.Duration.ofDays(10)))).isFalse();
        org.assertj.core.api.Assertions.assertThat(p.tooOld(null)).isFalse();
        p.setMaxJobAgeDays(90);
        org.assertj.core.api.Assertions.assertThat(p.tooOld(java.time.Instant.now().minus(java.time.Duration.ofDays(60)))).isFalse();
    }
}
