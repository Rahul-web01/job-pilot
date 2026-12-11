package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.profile.Profile;

class FresherRangeTest {

    private static Profile fresher() {
        Profile p = new Profile();
        p.setExperienceLevel("FRESHER");
        p.setYearsExperience("0");
        p.setFresherIncludeUnstated(true);
        return p;
    }

    @Test
    void rangesThatGoPastTwoYearsAreForExperiencedPeople() {
        assertThat(JobMatcher.experienceFit("Java Full stack Developer", "Experience: 0 - 6 years Not Disclosed", fresher())).isNull();
        assertThat(JobMatcher.experienceFit("Java Developer", "Experience: 0 - 3 years Not Disclosed", fresher())).isNull();
        assertThat(JobMatcher.experienceFit("Java Developer Fresher", "Experience: 0 - 3 years Not Disclosed", fresher())).isNotNull();
        assertThat(JobMatcher.experienceFit("Software Engineer", "Experience: 0 - 1 years", fresher())).isNotNull();
        assertThat(JobMatcher.experienceFit("Software Engineer", "We need 0-2 years of experience in Java.", fresher())).isNotNull();
        assertThat(JobMatcher.experienceFit("Backend Developer", "Build APIs in Java.", fresher())).isNotNull(); // doesn't say
        assertThat(JobMatcher.yearsRangeTop("Engineer", "Founded 2010 - 2020 years ago office")).isNull();
    }
}
