package com.jobpilot.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.Profile;

class NotFitTest {

    private static Job job(String title, String location, int score, int daysOld) {
        Job j = new Job();
        j.setTitle(title);
        j.setLocation(location);
        j.setScore(score);
        j.setStatus(JobStatus.SHORTLISTED);
        j.setSource("greenhouse");
        j.setDescription("Freshers welcome. 0-1 years of experience.");
        j.setPostedAt(Instant.now().minus(Duration.ofDays(daysOld)));
        return j;
    }

    @Test
    void saysWhyAJobDoesNotFit() {
        Profile p = new Profile();
        p.setExperienceLevel("FRESHER");
        Instant oldest = Instant.now().minus(Duration.ofDays(90));
        List<String> skip = List.of("Mumbai");
        assertThat(AutoSender.notFit(job("Software Engineer", "Pune, India", 60, 3), p, skip, oldest)).isNull();
        assertThat(AutoSender.notFit(job("Software Engineer", "Mumbai, India", 60, 3), p, skip, oldest)).startsWith("in a place you skip");
        assertThat(AutoSender.notFit(job("Software Engineer", "Pune, India", 60, 120), p, skip, oldest)).startsWith("older than");
        assertThat(AutoSender.notFit(job("PHP Developer", "Pune, India", 60, 3), p, skip, oldest)).isEqualTo("not your kind of role");
        assertThat(AutoSender.notFit(job("Senior Software Engineer", "Pune, India", 60, 3), p, skip, oldest)).isNotNull();
    }
}
