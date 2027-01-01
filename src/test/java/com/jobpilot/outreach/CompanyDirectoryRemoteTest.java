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
}
