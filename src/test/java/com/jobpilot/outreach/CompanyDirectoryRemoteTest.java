package com.jobpilot.outreach;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobStatus;
import org.junit.jupiter.api.Test;

class CompanyDirectoryRemoteTest {

    @Test
    void readsARemoteInTechCompanyFile() {
        String md = "---\ntitle: \"Zup\"\nslug: zup\nwebsite: https://www.zup.com.br/\nregion: other\nremote_policy: hybrid\n---\n\n"
                + "## Company blurb\n\n[Zup](https://zup.com.br) | We create technology!\n\n## Company size\n\n1000+\n";
        Job j = CompanyDirectory.remoteInTechProspect("zup", md);
        assertThat(j.getCompany()).isEqualTo("Zup");
        assertThat(j.getCompanyDomain()).isEqualTo("zup.com.br");
        assertThat(j.getStatus()).isEqualTo(JobStatus.PROSPECT);
        assertThat(j.getDescription()).isEqualTo("Zup | We create technology!");
        assertThat(j.getExternalKey()).isEqualTo("directory:rit:zup");
    }

    @Test
    void skipsAFileWithoutWebsite() {
        assertThat(CompanyDirectory.remoteInTechProspect("x", "---\ntitle: X\n---\nbody")).isNull();
        assertThat(CompanyDirectory.remoteInTechProspect("x", null)).isNull();
    }

    @Test
    void readsHiringWithoutWhiteboardsKeepingRemoteAndIndiaOnly() {
        String md = "- [Able](https://able.co/careers) | Lima, PE / Remote | Coding interview\n"
                + "- [Aalyria](https://ats.rippling.com/aalyria-careers/jobs) | Remote | Design exercise\n"
                + "- [Acme](https://www.acme.in/jobs) | Bengaluru, India | Chat\n"
                + "- [Local](https://local.com) | Berlin, Germany | Chat\n";
        var out = CompanyDirectory.hwwProspects(md);
        assertThat(out).extracting(Job::getCompanyDomain).containsExactly("able.co", "acme.in");
    }

    @Test
    void readsAwesomeRemoteCompaniesSectionOnly() {
        String md = "## Tools\n  1. [Slack](https://slack.com) - chat\n## Companies with \"remote DNA\"\n"
                + "  1. [10up](https://10up.com/careers/) - 10up makes the web better.\n"
                + "  1. [Foo](https://boards.greenhouse.io/foo) - ats link\n## Q&A\n  1. [X](https://x.com) - no\n";
        var out = CompanyDirectory.awesomeRemoteProspects(md);
        assertThat(out).extracting(Job::getCompanyDomain).containsExactly("10up.com");
        assertThat(out.get(0).getDescription()).isEqualTo("10up makes the web better.");
    }

    @Test
    void readsAWikidataRow() throws Exception {
        var row = new tools.jackson.databind.ObjectMapper().readTree("{\"c\":{\"value\":\"http://www.wikidata.org/entity/Q1397044\"},"
                + "\"name\":{\"value\":\"Faronics\"},\"site\":{\"value\":\"https://www.faronics.com\"},\"country\":{\"value\":\"Canada\"}}");
        Job j = CompanyDirectory.wikidataProspect(row);
        assertThat(j.getCompanyDomain()).isEqualTo("faronics.com");
        assertThat(j.getExternalKey()).isEqualTo("directory:wd:Q1397044");
        assertThat(j.getLocation()).isEqualTo("Canada");
    }

    @Test
    void aCompanyKnownOnlyByNameHasNoWebsiteYet() {
        Job j = CompanyDirectory.nameProspect("him:browserstack", " BrowserStack ", "India");
        assertThat(j.getCompany()).isEqualTo("BrowserStack");
        assertThat(j.getExternalKey()).isEqualTo("directory:him:browserstack");
        assertThat(j.getCompanyDomain()).isNull();
        assertThat(j.getUrl()).isNull();
        assertThat(j.getStatus()).isEqualTo(JobStatus.PROSPECT);
        assertThat(CompanyDirectory.nameProspect("him:", "X Corp", "Remote")).isNull();
        assertThat(CompanyDirectory.nameProspect("rmt:a", "A", "Remote")).isNull();
    }
}
