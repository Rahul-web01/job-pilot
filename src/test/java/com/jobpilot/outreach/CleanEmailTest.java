package com.jobpilot.outreach;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CleanEmailTest {

    @Test
    void dropsJunkScrapedFromPages() {
        assertThat(EmailFinderService.clean("emailhello@acme.com")).isNull();
        assertThat(EmailFinderService.clean("name@acme.com")).isNull();
        assertThat(EmailFinderService.clean("u85500dl2026ptc471789support@acme.com")).isNull();
        assertThat(EmailFinderService.clean("careers@acme.com")).isEqualTo("careers@acme.com");
        assertThat(EmailFinderService.clean("priya.sharma@acme.com")).isEqualTo("priya.sharma@acme.com");
    }
}
