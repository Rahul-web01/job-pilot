package com.jobpilot.profile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ResumeExperienceTest {

    @Test
    void readsTheFirstInternship() {
        String resume = """
                SUMMARY
                Java developer.
                EXPERIENCE
                Java Full Stack Intern, Adyapan\u00a0–\u00a0 Employee Management System Jul 2026 – Aug 2026
                Live: example.onrender.com | GitHub: github.com/x/y
                • Built and deployed a full-stack system using Java 17 and
                Spring Boot.
                • Secured it with Spring Security.
                PROJECTS
                JobPilot
                """;
        ResumeExperience e = ResumeExperience.from(resume);
        assertEquals("Java Full Stack Intern", e.title());
        assertEquals("Adyapan", e.company());
        assertEquals(7, e.fromMonth());
        assertEquals(2026, e.fromYear());
        assertEquals(8, e.toMonth());
        assertEquals(2026, e.toYear());
        assertFalse(e.current());
        assertEquals("Built and deployed a full-stack system using Java 17 and Spring Boot.\nSecured it with Spring Security.", e.description());
    }

    @Test
    void presentMeansCurrent() {
        ResumeExperience e = ResumeExperience.from("Experience\nBackend Intern at Acme Corp | Mar 2026 - Present\n- Wrote APIs\n");
        assertEquals("Backend Intern", e.title());
        assertEquals("Acme Corp", e.company());
        assertTrue(e.current());
        assertEquals(0, e.toYear());
    }

    @Test
    void noExperienceSection() {
        assertNull(ResumeExperience.from("EDUCATION\nB.Tech 2026\nPROJECTS\nX Jan 2025 – Feb 2025"));
    }
}
