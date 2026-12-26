package com.jobpilot.outreach;

import static org.assertj.core.api.Assertions.assertThat;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import org.junit.jupiter.api.Test;

class DraftWriterTest {

    static final String RESUME = """
            Experience
            Java Full Stack Intern, Adyapan – Employee Management System | Jul 2026 – Aug 2026
            • Built and deployed a full-stack Employee Management System using Java 17, Spring Boot, Spring Data JPA and MySQL; layered design.
            Projects
            ScholarSpace – Study-Material Hub | Python, SQLite | Aug 2025
            • Organized 750+ notes with a Python serverless search API.
            """;

    private static Job job(String company, String desc) {
        Job j = new Job();
        j.setCompany(company);
        j.setTitle("Java Developer");
        j.setDescription(desc);
        return j;
    }

    private static Profile profile() {
        Profile p = new Profile();
        p.setFirstName("Rahul");
        p.setLastName("Singh");
        p.setSkills("Java\nSpring Boot\nMySQL\nReact");
        p.setResumeText(RESUME);
        return p;
    }

    @Test
    void mentionsWhatTheCompanyDoesTheSkillsAndTheBestMatchingProject() {
        Job j = job("Acme", "Acme is a fintech startup building payment APIs for small shops. You will build Spring Boot services on MySQL in Java.");
        String body = DraftWriter.middle(j, profile(), "");
        assertThat(body).contains("I read that Acme is a fintech startup building payment APIs for small shops");
        assertThat(body).contains("Java, Spring Boot and MySQL").doesNotContain("React");
        assertThat(body).contains("during my internship at Adyapan, I built and deployed a full-stack Employee Management System");
        assertThat(body).doesNotContain("applied"); // no form was submitted, so it doesn't claim one
    }

    @Test
    void usesTheWebsiteDescriptionWhenThePostSaysNothingAboutTheCompany() {
        String body = DraftWriter.middle(job("Zeta", "Looking for a Java developer."), profile(), "Banking tech for the next billion users.");
        assertThat(body).contains("(\"Banking tech for the next billion users\")");
    }

    @Test
    void ignoresJobBoardDescriptionsAndCertificatesAndFixesSkillCase() {
        Profile p = profile();
        p.setSkills("python\njavascript\ngit");
        p.setResumeText(RESUME + "Certifications\n• Software Engineering Job Simulation – python javascript git badge\n");
        String body = DraftWriter.middle(job("Bizongo", "python javascript git"), p, "Explore 5 Lacs+ latest job vacancies in India");
        assertThat(body).doesNotContain("vacancies").doesNotContain("Simulation").contains("Python, JavaScript and Git");
    }

    @Test
    void directoryCompaniesGetAnOpenApplication() {
        Job j = job("Razorpay", "Payments platform with APIs built in Java and Spring Boot on MySQL.");
        j.setSource("directory");
        String body = DraftWriter.middle(j, profile(), "India's full-stack financial solutions company");
        assertThat(body).contains("Razorpay").contains("India's full-stack financial solutions company")
                .contains("I work mostly with Java, Spring Boot, MySQL and React").doesNotContain("The role asks for");
        assertThat(DraftWriter.subject(j, profile())).contains("Razorpay");
    }

    @Test
    void differentCompaniesGetDifferentWording() {
        long distinct = java.util.stream.Stream.of("Acme", "Zeta", "Globex", "Initech", "Umbrella", "Hooli")
                .map(c -> DraftWriter.middle(job(c, "Java and Spring Boot"), profile(), "").replace(c, "X").lines().findFirst().orElse(""))
                .distinct().count();
        assertThat(distinct).isGreaterThan(1);
    }
}
