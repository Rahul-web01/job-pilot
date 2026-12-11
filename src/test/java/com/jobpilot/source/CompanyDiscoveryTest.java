package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.source.CompanyDiscovery.Board;
import com.jobpilot.source.CompanyDiscovery.Found;

class CompanyDiscoveryTest {

    @Test
    void findsCompaniesOnNoLoginHiringTools() {
        var found = CompanyDiscovery.find("""
                Apply at https://jobs.lever.co/hevodata/21fbe701-e71b/apply or https://job-boards.greenhouse.io/groww/jobs/123
                https://boards.greenhouse.io/embed/job_app?for=postman&token=9 and https://jobs.ashbyhq.com/sarvam/abc
                https://www.careers-page.com/peoples-growth-hr-solutions/job/LR355V6X/apply
                https://acme-labs.recruitee.com/o/backend-intern and https://20four7va.breezy.hr/p/d2cc-java
                https://sunking.pinpointhq.com/en/postings/12d16dd9 and https://ats.rippling.com/acme-ai/jobs/96601a74
                ignore https://www.careers-page.com/api/v1.0/c/x and https://jobs.lever.co/embed
                """);
        assertThat(found).containsExactly(
                new Found(Board.GREENHOUSE, "groww"), new Found(Board.GREENHOUSE, "postman"),
                new Found(Board.LEVER, "hevodata"), new Found(Board.ASHBY, "sarvam"),
                new Found(Board.MANATAL, "peoples-growth-hr-solutions"),
                new Found(Board.RECRUITEE, "acme-labs"), new Found(Board.BREEZY, "20four7va"),
                new Found(Board.PINPOINT, "sunking"), new Found(Board.RIPPLING, "acme-ai"));
    }
}
