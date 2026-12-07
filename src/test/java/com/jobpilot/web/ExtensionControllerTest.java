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
}
