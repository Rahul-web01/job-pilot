package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jobpilot.autopilot.AutopilotFitAccess;
import com.jobpilot.profile.Profile;
import com.jobpilot.source.JobPosting;

class SkipLocationsTest {

    private static final List<String> WANT = List.of("india", "hyderabad", "pune", "noida", "remote");
    private static final List<String> SKIP = List.of("bangalore", "bengaluru", "mumbai");

    @Test
    void jobsOnlyInSkippedCitiesAreSkipped() {
        assertThat(JobMatcher.onlyInSkippedPlaces("Bengaluru, KA, India", SKIP, WANT)).isTrue();
        assertThat(JobMatcher.onlyInSkippedPlaces("Mumbai, Maharashtra, India", SKIP, WANT)).isTrue();
        // the other place is abroad, so it's still only Bengaluru for you
        assertThat(JobMatcher.onlyInSkippedPlaces("Bengaluru, India; Remote, United States", SKIP, WANT)).isTrue();
    }

    @Test
    void jobsAlsoInAPlaceYouWantAreKept() {
        assertThat(JobMatcher.onlyInSkippedPlaces("Bengaluru, India; Pune, India", SKIP, WANT)).isFalse();
        assertThat(JobMatcher.onlyInSkippedPlaces("Pune, MH, India", SKIP, WANT)).isFalse();
        assertThat(JobMatcher.onlyInSkippedPlaces("Remote (India)", SKIP, WANT)).isFalse();
        assertThat(JobMatcher.onlyInSkippedPlaces("Bengaluru, India", List.of(), WANT)).isFalse();
    }

    @Test
    void matcherDropsThem() {
        Profile p = new Profile();
        p.setTargetTitles("software engineer");
        p.setSkills("java");
        p.setLocations(String.join("\n", WANT));
        p.setSkipLocations(String.join("\n", SKIP));
        var matcher = new JobMatcher();
        assertThat(matcher.evaluate(posting("Bengaluru, KA, India"), p).keep()).isFalse();
        assertThat(matcher.evaluate(posting("Pune, MH, India"), p).keep()).isTrue();
        assertThat(AutopilotFitAccess.fits("Bengaluru, KA, India", 95, p)).isFalse();
        assertThat(AutopilotFitAccess.fits("Pune, MH, India", 95, p)).isTrue();
    }

    private static JobPosting posting(String location) {
        return new JobPosting("smartrecruiters", "1", "acme", "Acme", "Software Engineer", location, "https://example.com",
                "Java", null);
    }
}
