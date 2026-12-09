package com.jobpilot.apply;

import static org.assertj.core.api.Assertions.assertThat;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

import com.jobpilot.job.JobStatus;

class LinkApplyServiceTest {

    @Test
    void findsEveryLinkInWhatYouPasted() {
        var links = LinkApplyService.links("""
                https://www.careers-page.com/supersourcing/job/QW86X5V6/apply
                also this one: https://jobs.lever.co/acme/123, and
                https://www.careers-page.com/supersourcing/job/QW86X5V6/apply
                not a link: careers-page.com/x
                """);
        assertThat(links).containsExactly("https://www.careers-page.com/supersourcing/job/QW86X5V6/apply", "https://jobs.lever.co/acme/123");
    }

    @Test
    void readsTheJobFromItsPage() {
        var page = Jsoup.parse("""
                <html><head><title>Java Developer - Supersourcing</title>
                <meta property="og:description" content="Build Spring Boot services."></head>
                <body><header>Menu</header><h1>Java Developer</h1><p>Location: Pune, Maharashtra</p>
                <p>2+ years of Java.</p><script>var x = 1;</script></body></html>
                """, "https://www.careers-page.com/supersourcing/job/QW86X5V6/apply");

        var job = LinkApplyService.fromPage("https://www.careers-page.com/supersourcing/job/QW86X5V6/apply", page);

        assertThat(job.getTitle()).isEqualTo("Java Developer");
        assertThat(job.getCompany()).isEqualTo("Supersourcing");
        assertThat(job.getLocation()).isEqualTo("Pune, India");
        assertThat(job.getSource()).isEqualTo("link");
        assertThat(job.getExternalKey()).isEqualTo("link:https://www.careers-page.com/supersourcing/job/QW86X5V6/apply");
        assertThat(job.getStatus()).isEqualTo(JobStatus.SHORTLISTED);
        assertThat(job.getDescription()).contains("Build Spring Boot services.").contains("2+ years of Java").doesNotContain("var x");
    }

    @Test
    void namesTheCompanyFromTheTitleOrTheAddress() {
        assertThat(LinkApplyService.companyFromTitle("Software Engineer at Acme Labs")).isEqualTo("Acme Labs");
        assertThat(LinkApplyService.companyFromTitle("Backend Engineer | Zeta")).isEqualTo("Zeta");
        assertThat(LinkApplyService.companyFromTitle("Careers")).isNull();
        var job = LinkApplyService.fromPage("https://jobs.example.com/123", Jsoup.parse("<html><body>Work from home role</body></html>"));
        assertThat(job.getCompany()).isEqualTo("jobs.example.com");
        assertThat(job.getLocation()).isEqualTo("Remote (India)");
    }

    @Test
    void ignoresTheJobBoardsOwnName() {
        String url = "https://www.careers-page.com/global-coordination-center/job/V63487RR";
        var page = Jsoup.parse("<html><head><title>Junior Python Developer (India) - Global Coordination Center | Career Page</title>"
                + "<meta property=\"og:site_name\" content=\"Manatal\"></head><body>Hyderabad</body></html>", url);
        var job = LinkApplyService.fromPage(url, page);
        assertThat(job.getCompany()).isEqualTo("Global Coordination Center");
        assertThat(job.getTitle()).isEqualTo("Junior Python Developer (India)");
        assertThat(job.getLocation()).isEqualTo("Hyderabad, India");
    }

    @Test
    void namesTheCompanyFromTheHiringSitesAddress() {
        assertThat(LinkApplyService.companyFromAddress("https://labcorp.wd1.myworkdayjobs.com/en-US/External/job/Mumbai-India/Intern_2638444/apply")).isEqualTo("Labcorp");
        assertThat(LinkApplyService.companyFromAddress("https://jobs.lever.co/hevodata/21fbe701")).isEqualTo("Hevodata");
        assertThat(LinkApplyService.companyFromAddress("https://www.careers-page.com/peoples-growth-hr-solutions/job/LR355V6X")).isEqualTo("Peoples Growth Hr Solutions");
        assertThat(LinkApplyService.companyFromAddress("https://acme.com/careers")).isNull();
    }
}
