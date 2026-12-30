package com.jobpilot.tailor;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.SkillVocabulary;

class AtsCheckTest {

    private static Profile profile() {
        Profile p = new Profile();
        p.setFirstName("Asha");
        p.setLastName("Verma");
        p.setEmail("asha@example.com");
        p.setPhone("+91 98765 43210");
        p.setSkills("Java\nSpring Boot\nDocker");
        p.setResumeText("Built a REST API with Spring Boot and Java, packaged with Docker.");
        return p;
    }

    @Test
    void readsContactAndSplitsKeywords() {
        String pdfText = "Asha Verma\nasha@example.com | 9876543210\nSkills: Java, Spring Boot\n";
        var r = AtsCheck.check(pdfText, 1, profile(), "We need Java, Spring Boot, Docker and Kafka experience.");
        assertThat(r.contactOk()).isTrue();
        assertThat(r.found()).containsExactly("Java", "Spring Boot");
        assertThat(r.addable()).containsExactly("Docker");
        assertThat(r.gaps()).containsExactly("Kafka");
        assertThat(r.coverage()).isEqualTo(50);
    }

    @Test
    void flagsIconGlyphsAndMissingEmail() {
        String pdfText = "Asha Verma  9876543210";
        var r = AtsCheck.check(pdfText, 3, profile(), "Java");
        assertThat(r.emailOk()).isFalse();
        assertThat(r.garbled()).isTrue();
        assertThat(r.contactOk()).isFalse();
    }

    @Test
    void vocabularyKeepsWordsApart() {
        assertThat(SkillVocabulary.in("Java and JavaScript, C++ and Node.js; let's go").stream().map(SkillVocabulary.Skill::name))
                .contains("Java", "JavaScript", "C++", "Node.js").doesNotContain("Go");
        assertThat(SkillVocabulary.in("experience with Javanese culture")).isEmpty();
    }

    @Test
    void parsesInterviewQuestions() {
        List<InterviewPrepService.Question> qs = new ArrayList<>();
        List<String> ask = new ArrayList<>();
        InterviewPrepService.parse("1. **Q:** What is Spring Boot?\nA: Mention your REST API project.\nQ: Tell me about yourself\n"
                + "ASK: What does the first month look like?\n", qs, ask);
        assertThat(qs).extracting(InterviewPrepService.Question::question).containsExactly("What is Spring Boot?", "Tell me about yourself");
        assertThat(qs.get(0).hint()).isEqualTo("Mention your REST API project.");
        assertThat(ask).containsExactly("What does the first month look like?");
    }

    @Test
    void topicQuotesTheResumeBulletNotTheSkillsList() {
        var kafka = SkillVocabulary.ALL.stream().filter(k -> k.name().equals("Kafka")).findFirst().orElseThrow();
        String resume = "Skills: Java, Kafka, Docker, Redis, SQL\n• Built an order service that publishes events to Kafka for 3 consumers.\n";
        assertThat(InterviewPrepService.resumeLine(resume, kafka)).isEqualTo("Built an order service that publishes events to Kafka for 3 consumers.");
    }
}
