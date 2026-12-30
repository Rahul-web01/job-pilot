package com.jobpilot.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import com.jobpilot.inbox.InboxReply;
import com.jobpilot.inbox.ReplyKind;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobStatus;

class ResultsControllerTest {

    private static Job job(long id, String source, JobStatus status, boolean applied) {
        Job j = new Job();
        ReflectionTestUtils.setField(j, "id", id);
        j.setSource(source);
        j.setStatus(status);
        j.setFoundAt(Instant.now());
        if (applied) j.setFormAppliedAt(Instant.now());
        return j;
    }

    @Test
    void countsRepliesPerSourceAndOnlyHumanOnes() {
        InboxReply interview = new InboxReply();
        interview.setJobId(1L);
        interview.setKind(ReplyKind.INTERVIEW);
        InboxReply auto = new InboxReply();
        auto.setJobId(2L);
        auto.setKind(ReplyKind.AUTO_REPLY);
        var r = ResultsController.report(List.of(job(1, "greenhouse", JobStatus.APPLIED, true), job(2, "greenhouse", JobStatus.APPLIED, true),
                job(3, "linkedin-guest", JobStatus.APPLIED, true), job(4, "linkedin-guest", JobStatus.NOT_FIT, false)), List.of(), List.of(interview, auto), 90);
        var gh = r.bySource().get(0);
        assertThat(gh.name).isEqualTo("Greenhouse");
        assertThat(gh.applied).isEqualTo(2);
        assertThat(gh.replied).isEqualTo(1);
        assertThat(gh.interviews).isEqualTo(1);
        assertThat(gh.replyRate()).isEqualTo(50);
        assertThat(r.bySource().get(1).name).isEqualTo("Linkedin");
        assertThat(r.total().found).isEqualTo(3); // not-a-fit jobs aren't counted
    }
}
