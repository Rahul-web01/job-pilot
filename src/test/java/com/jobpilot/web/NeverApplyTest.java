package com.jobpilot.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;

class NeverApplyTest {

    private static Job job(String source, String url) {
        Job j = new Job();
        j.setSource(source);
        j.setUrl(url);
        return j;
    }

    @Test
    void shineIsNeverAppliedTo() {
        assertThat(AutoSender.neverApply(job("shine", "https://www.shine.com/jobs/java-developer/acme/123"))).isTrue();
        assertThat(AutoSender.neverApply(job("google", "https://www.shine.com/jobs/x/y/1"))).isTrue();
        assertThat(AutoSender.neverApply(job("greenhouse", "https://job-boards.greenhouse.io/acme/jobs/1"))).isFalse();
        assertThat(AutoSender.neverApply(job("apna", "https://apna.co/job/1"))).isTrue();
        assertThat(AutoSender.neverApply(job("lever", "https://jobs.lever.co/apnaclub/1"))).isFalse();
    }
}
