package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.profile.Profile;
import com.jobpilot.source.JobPosting;

class JobMatcherExperienceTest {

    static Profile profile(String level, String years) {
        Profile p = new Profile();
        p.setTargetTitles("software engineer\nbackend\nintern\njava");
        p.setSkills("java\nspring boot\nkafka");
        p.setLocations("india\nbengaluru");
        p.setExperienceLevel(level);
        p.setYearsExperience(years);
        return p;
    }

    static JobMatcher.Match eval(Profile p, String title, String desc) {
        return new JobMatcher().evaluate(new JobPosting("t", "1", null, "Acme", title, "Bengaluru, India", "u", desc, null), p);
    }

    @Test
    void fresherDropsSeniorRolesAndKeepsEntryLevel() {
        Profile fresher = profile("FRESHER", "0");
        String desc = "Build Java and Spring Boot services with Kafka.";
        assertThat(eval(fresher, "Senior Software Engineer", desc).keep()).isFalse();
        assertThat(eval(fresher, "Software Engineer 3", desc).keep()).isFalse();
        assertThat(eval(fresher, "Intermediate Backend Engineer, India", desc).keep()).isFalse();
        assertThat(eval(fresher, "Staff Software Engineer", desc).keep()).isFalse();
        assertThat(eval(fresher, "Software Engineer, Intern", desc).keep()).isTrue();
        assertThat(eval(fresher, "Software Engineer I", desc).keep()).isTrue();
        assertThat(eval(fresher, "Junior Java Developer", desc).keep()).isTrue();
        // a plain title that doesn't say who it's for is usually for experienced people: not for a fresher
        assertThat(eval(fresher, "Software Engineer", desc).keep()).isFalse();
    }

    @Test
    void fresherOnlyGetsJobsAskingForUnderTwoYears() {
        Profile fresher = profile("FRESHER", "0");
        assertThat(eval(fresher, "Software Engineer", "You have 4+ years of experience building backends in Java.").keep()).isFalse();
        assertThat(eval(fresher, "Software Engineer", "2 years of experience with Java preferred.").keep()).isFalse();
        assertThat(eval(fresher, "Junior Software Engineer", "2+ years of experience with Java.").keep()).isFalse();
        assertThat(eval(fresher, "Software Engineer", "0-1 years of experience with Java.").keep()).isTrue();
        assertThat(eval(fresher, "Java Developer", "Experience: 0 to 1 years. Freshers welcome.").keep()).isTrue();
    }

    @Test
    void fresherSeesYearsWrittenAnyWay() {
        Profile fresher = profile("FRESHER", "0");
        // years in the title
        assertThat(eval(fresher, "Java Developer (React+AWS) - 6 to 10 Years - Bengaluru", "Java").keep()).isFalse();
        assertThat(eval(fresher, "Junior Java Developer (3+ yrs)", "Java").keep()).isFalse();
        // "Experience:" before the number
        assertThat(eval(fresher, "Java Developer Trainee", "Location: Pune. Experience: 8+ Yrs. Java, Spring.").keep()).isFalse();
        assertThat(eval(fresher, "Junior Java Developer", "Exp - 5 to 8 years in Java").keep()).isFalse();
        assertThat(eval(fresher, "Junior Java Developer", "Experience required: minimum 3 years").keep()).isFalse();
    }

    @Test
    void experiencedDropsInternshipsAndJobsFarAboveTheirYears() {
        Profile exp = profile("EXPERIENCED", "2");
        assertThat(eval(exp, "Software Engineer, Intern", "Java").keep()).isFalse();
        assertThat(eval(exp, "Backend Engineer", "Requires 8+ years of experience in Java.").keep()).isFalse();
        assertThat(eval(exp, "Senior Backend Engineer", "Java").keep()).isFalse();
        assertThat(eval(exp, "Backend Engineer", "2+ years of experience in Java.").keep()).isTrue();
        assertThat(eval(profile("EXPERIENCED", "5"), "Senior Backend Engineer", "5+ years of experience").keep()).isTrue();
    }

    @Test
    void levelWordsAloneDoNotMatchOtherFields() {
        Profile fresher = profile("FRESHER", "0");
        assertThat(eval(fresher, "Product Management Intern", "Java").keep()).isFalse();
        assertThat(eval(fresher, "Finance Intern", "Java").keep()).isFalse();
        assertThat(eval(fresher, "Software Engineer, Intern", "Java").keep()).isTrue();
        assertThat(eval(fresher, "Java Developer Intern", "Java").keep()).isTrue();
    }

    @Test
    void remoteAbroadIsNotYourLocation() {
        var want = java.util.List.of("india", "bengaluru", "remote");
        assertThat(JobMatcher.locationMatches("Remote - India", want)).isTrue();
        assertThat(JobMatcher.locationMatches("Bengaluru", want)).isTrue();
        assertThat(JobMatcher.locationMatches("Remote", want)).isTrue();
        assertThat(JobMatcher.locationMatches("Remote - USA", want)).isFalse();
        assertThat(JobMatcher.locationMatches("Remote - UK or North Macedonia", want)).isFalse();
        assertThat(JobMatcher.locationMatches("Dublin", want)).isFalse();
    }

    @Test
    void noLevelMeansNoChange() {
        Profile none = profile(null, null);
        assertThat(eval(none, "Senior Software Engineer", "Java").keep()).isTrue();
    }

    @Test
    void readsRequiredYears() {
        assertThat(JobMatcher.yearsRequired("3+ years of experience and 5 years in Go")).isEqualTo(3);
        assertThat(JobMatcher.yearsRequired("Minimum 2-4 yrs experience in backend")).isEqualTo(2);
        assertThat(JobMatcher.yearsRequired("Founded 15 years ago, we build payments.")).isNull();
        assertThat(JobMatcher.yearsRequired("A 6-month internship")).isNull();
    }

    @Test
    void readsPayWrittenAnyWay() {
        assertThat(JobMatcher.payLpa("CTC: 15-20 LPA")).isEqualTo(20.0);
        assertThat(JobMatcher.payLpa("Salary ₹18,00,000 per annum")).isEqualTo(18.0);
        assertThat(JobMatcher.payLpa("Compensation: ₹1.5M – ₹2.5M")).isEqualTo(25.0);
        assertThat(JobMatcher.payLpa("Stipend ₹60,000/month")).isEqualTo(7.2);
        assertThat(JobMatcher.payLpa("Competitive pay")).isNull();
    }

    @Test
    void bangaloreOnlyWhenItPaysEnoughAndNeverUnpaid() {
        Profile fresher = profile("FRESHER", "0");
        fresher.setLocations("india");
        fresher.setSkipLocations("bangalore\nbengaluru\nmumbai");
        fresher.setPaidPlaces("bangalore\nbengaluru");
        var matcher = new JobMatcher();
        var blrRich = new JobPosting("t", "1", null, "Acme", "Junior Java Developer", "Bengaluru, India", "u", "CTC 16-22 LPA. Java.", null);
        var blrPoor = new JobPosting("t", "2", null, "Acme", "Junior Java Developer", "Bengaluru, India", "u", "CTC 6-8 LPA. Java.", null);
        var blrUnknown = new JobPosting("t", "3", null, "Acme", "Junior Java Developer", "Bengaluru, India", "u", "Java.", null);
        var mumbaiRich = new JobPosting("t", "4", null, "Acme", "Junior Java Developer", "Mumbai, India", "u", "CTC 16-22 LPA. Java.", null);
        var unpaid = new JobPosting("t", "5", null, "Acme", "Java Intern", "Pune, India", "u", "This is an unpaid internship. Java.", null);
        assertThat(matcher.evaluate(blrRich, fresher).keep()).isTrue();
        assertThat(matcher.evaluate(blrPoor, fresher).keep()).isFalse();
        assertThat(matcher.evaluate(blrUnknown, fresher).keep()).isFalse();
        assertThat(matcher.evaluate(mumbaiRich, fresher).keep()).isFalse();
        assertThat(matcher.evaluate(unpaid, fresher).keep()).isFalse();
    }

    @Test
    void fresherCanAlsoGetJobsThatDontSay() {
        Profile fresher = profile("FRESHER", "0");
        assertThat(eval(fresher, "Java Developer", "Java and Spring Boot.").keep()).isFalse();
        fresher.setFresherIncludeUnstated(true);
        assertThat(eval(fresher, "Java Developer", "Java and Spring Boot.").keep()).isTrue();
        assertThat(eval(fresher, "Java Developer", "3+ years of experience in Java.").keep()).isFalse();
        assertThat(eval(fresher, "Senior Java Developer", "Java").keep()).isFalse();
    }

    @Test
    void remoteSomewhereElseIsNotRemoteForYou() {
        var places = java.util.List.of("india", "remote");
        assertThat(JobMatcher.locationMatches("Vietnam; Remote", places)).isFalse();
        assertThat(JobMatcher.locationMatches("Seoul, Korea, South Korea; Remote", places)).isFalse();
        assertThat(JobMatcher.locationMatches("India; Remote", places)).isTrue();
        assertThat(JobMatcher.locationMatches("Remote (Bangladesh, India, Philippines)", places)).isTrue();
        assertThat(JobMatcher.locationMatches("Remote (Worldwide)", places)).isTrue();
    }
}
