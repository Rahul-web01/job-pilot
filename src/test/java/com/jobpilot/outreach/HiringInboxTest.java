package com.jobpilot.outreach;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HiringInboxTest {
    @Test
    void onlyHiringAndGeneralInboxes() {
        assertThat(OutreachService.HIRING_INBOX.matcher("hr@acme.com").find()).isTrue();
        assertThat(OutreachService.HIRING_INBOX.matcher("careers@acme.in").find()).isTrue();
        assertThat(OutreachService.HIRING_INBOX.matcher("info@acme.com").find()).isTrue();
        assertThat(OutreachService.HIRING_INBOX.matcher("saket@acme.com").find()).isFalse();
        assertThat(OutreachService.HIRING_INBOX.matcher("support@acme.com").find()).isFalse();
        assertThat(OutreachService.HIRING_INBOX.matcher("business@acme.com").find()).isFalse();
    }
}
