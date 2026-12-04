package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.apply.ApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.search.JobMatcher;

import tools.jackson.databind.json.JsonMapper;

class KekaAndSmartRecruitersSourceTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    // Trimmed from a real Keka careers feed
    private static final String KEKA = """
            [{"id": 148339, "title": "Java Developer Intern",
              "description": "<div><strong>Experience: 0-1 Years</strong></div><div>Build APIs in Java and Spring Boot.</div>",
              "jobLocations": [{"id": 29, "name": "Hyderabad (Hitech City)", "city": "Hyderabad", "countryName": "India"},
                               {"id": 30, "name": "Pune", "city": "Pune", "countryName": "India"}],
              "experience": "1.5 Yrs - 3 Yrs", "publishedOn": "2026-11-25T06:08:37.643Z"}]
            """;

    // Trimmed from a real SmartRecruiters posting
    private static final String SMART = """
            {"id": "744000164002890", "name": "Associate Software Engineer ", "uuid": "8ec29936-9768-44ed-bfc7-888f5ab06038",
             "company": {"identifier": "Freshworks", "name": "Freshworks"}, "releasedDate": "2026-12-03T06:56:46.822Z",
             "location": {"city": "Hyderabad", "country": "in", "remote": true, "fullLocation": "Hyderabad, , India"},
             "experienceLevel": {"id": "entry_level", "label": "Entry Level"},
             "postingUrl": "https://jobs.smartrecruiters.com/Freshworks/744000164002890-associate-software-engineer",
             "jobAd": {"sections": {"jobDescription": {"title": "Job Description", "text": "<p>Write <b>Java</b> services.</p>"},
                                    "qualifications": {"title": "Qualifications", "text": "<ul><li>B.Tech 2026</li></ul>"}}}}
            """;

    @Test
    void readsKekaJobs() throws Exception {
        var jobs = KekaSource.parse(JSON.readTree(KEKA), "cloudthat");
        assertThat(jobs).hasSize(1);
        var j = jobs.get(0);
        assertThat(j.source()).isEqualTo("keka");
        assertThat(j.externalKey()).isEqualTo("keka:148339");
        assertThat(j.company()).isEqualTo("Cloudthat");
        assertThat(j.location()).isEqualTo("Hyderabad, India; Pune, India");
        assertThat(j.url()).isEqualTo("https://cloudthat.keka.com/careers/jobdetails/148339");
        assertThat(j.description()).startsWith("Experience: 1 to 3 years of experience.").contains("Spring Boot");
        assertThat(j.postedAt()).isNotNull();
    }

    @Test
    void turnsKekaExperienceIntoASentence() {
        assertThat(KekaSource.experienceLine("0-1")).isEqualTo("Experience: 0 to 1 years of experience.");
        assertThat(KekaSource.experienceLine("2+ Yrs")).isEqualTo("Experience: 2 years of experience.");
        assertThat(KekaSource.experienceLine("Fresher")).isNull();
        assertThat(KekaSource.experienceLine(null)).isNull();
    }

    @Test
    void readsSmartRecruitersPostings() throws Exception {
        var j = SmartRecruitersSource.parse(JSON.readTree(SMART), "freshworks");
        assertThat(j.externalKey()).isEqualTo("smartrecruiters:8ec29936-9768-44ed-bfc7-888f5ab06038");
        assertThat(j.board()).isEqualTo("Freshworks");
        assertThat(j.company()).isEqualTo("Freshworks");
        assertThat(j.title()).isEqualTo("Associate Software Engineer");
        assertThat(j.location()).isEqualTo("Hyderabad, India (Remote)");
        assertThat(j.description()).startsWith("Experience level: Entry Level").contains("Write Java services.", "B.Tech 2026");
    }

    @Test
    void opensTheRightApplicationForm() {
        Job keka = new Job();
        keka.setSource("keka");
        keka.setExternalKey("keka:148339");
        keka.setUrl("https://cloudthat.keka.com/careers/jobdetails/148339");
        assertThat(ApplyService.applyUrl(keka)).isEqualTo("https://cloudthat.keka.com/careers/applyjob/148339");
        assertThat(ApplyService.canAutoFill(keka)).isTrue();

        Job smart = new Job();
        smart.setSource("smartrecruiters");
        smart.setBoard("Freshworks");
        smart.setExternalKey("smartrecruiters:8ec29936-9768-44ed-bfc7-888f5ab06038");
        assertThat(ApplyService.applyUrl(smart)).isEqualTo(
                "https://jobs.smartrecruiters.com/oneclick-ui/company/Freshworks/publication/8ec29936-9768-44ed-bfc7-888f5ab06038"
                        + "?dcr_ci=Freshworks");
        assertThat(ApplyService.canAutoFill(smart)).isFalse(); // its bot protection blocks automated Chrome

        Job remotive = new Job();
        remotive.setSource("remotive");
        assertThat(ApplyService.canAutoFill(remotive)).isFalse();
    }

    @Test
    void decimalYearsAreNotMisread() {
        // "1.5 Years – 3 Years" is a 1-3 year range, not "5 years" or "3 years" (which dropped the job for a fresher)
        assertThat(com.jobpilot.search.JobMatcherTestAccess.yearsRequired("Experience: 1.5 Years – 3 Years in Java")).isEqualTo(1);
        assertThat(com.jobpilot.search.JobMatcherTestAccess.yearsRequired("2.5+ years of experience")).isEqualTo(2);
        assertThat(com.jobpilot.search.JobMatcherTestAccess.yearsRequired("Experience: 1 to 3 years of experience.")).isEqualTo(1);
    }

    @Test
    void titleFilterUsedBeforeFetchingDetails() {
        var titles = java.util.List.of("java", "software engineer", "intern");
        var skip = java.util.List.of("senior");
        assertThat(JobMatcher.titleWanted("Associate Software Engineer", titles, skip)).isTrue();
        assertThat(JobMatcher.titleWanted("Senior Software Engineer", titles, skip)).isFalse();
        assertThat(JobMatcher.titleWanted("Marketing Intern", titles, skip)).isFalse();
    }
}
