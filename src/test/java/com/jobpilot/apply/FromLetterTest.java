package com.jobpilot.apply;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;

class FromLetterTest {

    private static Job job() {
        Job j = new Job();
        j.setCoverLetter("Dear Hiring Team,\n\nI'm applying for the Java Developer role at Acme. The role asks for Java and Spring.\n\n"
                + "As an intern, I built an Employee Management System.\n\nBest regards,\nRahul Singh");
        return j;
    }

    @Test
    void answersWhyQuestionsFromTheTailoredLetter() {
        String a = ApplyService.fromLetter("Why do you want to join Acme?", "textarea", job());
        assertThat(a).startsWith("I'm applying for the Java Developer role at Acme.").contains("Employee Management System");
        assertThat(ApplyService.fromLetter("Cover letter", "textarea", job())).startsWith("Dear Hiring Team");
    }

    @Test
    void leavesOtherQuestionsAlone() {
        assertThat(ApplyService.fromLetter("What is your expected CTC?", "text", job())).isNull();
    }
}
