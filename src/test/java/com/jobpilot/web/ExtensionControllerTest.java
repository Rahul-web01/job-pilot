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
}
