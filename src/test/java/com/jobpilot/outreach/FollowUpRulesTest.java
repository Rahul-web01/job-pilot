package com.jobpilot.outreach;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;

class FollowUpRulesTest {

    private final OutreachEmailRepository emails = mock(OutreachEmailRepository.class);
    private final ContactRepository contacts = mock(ContactRepository.class);
    private final JobRepository jobs = mock(JobRepository.class);
    private final OutreachService service = new OutreachService(emails, contacts, jobs, null, null, null, null);
    private final Job job = new Job();

    FollowUpRulesTest() {
        job.setStatus(JobStatus.APPLIED);
        when(jobs.findById(any())).thenReturn(Optional.of(job));
        when(contacts.findById(any())).thenReturn(Optional.of(new Contact()));
    }

    private OutreachEmail sent(String to, int daysAgo) {
        OutreachEmail e = new OutreachEmail();
        e.setJobId(1L);
        e.setContactId(2L);
        e.setToEmail(to);
        e.setStatus(OutreachStatus.SENT);
        e.setSentAt(Instant.now().minus(Duration.ofDays(daysAgo)));
        return e;
    }

    @Test
    void oneFollowUpToCompaniesBetweenSixAndThirtyDays() {
        assertTrue(service.followUpDue(sent("hr@acme.com", 8)));
        assertFalse(service.followUpDue(sent("hr@acme.com", 3)), "too soon");
        assertFalse(service.followUpDue(sent("hr@acme.com", 45)), "too late");
        assertFalse(service.followUpDue(sent("contactus@shine.com", 8)), "job site, not the company");
    }

    @Test
    void notWhenTheAddressWasWrongOrTheJobMovedOn() {
        when(contacts.findById(any())).thenReturn(Optional.empty());
        assertFalse(service.followUpDue(sent("hrmetalex123@gmail.com", 8)), "address removed as copied from another job");
        when(contacts.findById(any())).thenReturn(Optional.of(new Contact()));
        job.setStatus(JobStatus.INTERVIEW);
        assertFalse(service.followUpDue(sent("hr@acme.com", 8)), "already at interview");
    }
}
