package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.profile.Profile;

class WorthOpeningTest {

    @Test
    void onlyTitlesThatCouldFitAreOpened() {
        Profile p = new Profile();
        p.setTargetTitles("java\nsoftware engineer\ngraduate engineer\ntrainee");
        p.setExcludeTitleWords(".net\nphp");
        assertThat(JobMatcher.worthOpening("Java Developer", p)).isTrue();
        assertThat(JobMatcher.worthOpening("Graduate Engineer Trainee", p)).isTrue();
        assertThat(JobMatcher.worthOpening("Senior Software Engineer", p)).isFalse();
        assertThat(JobMatcher.worthOpening("PHP Developer", p)).isFalse();
        assertThat(JobMatcher.worthOpening("Sales Executive", p)).isFalse();
    }
}
