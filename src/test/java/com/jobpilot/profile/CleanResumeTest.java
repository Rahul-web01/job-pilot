package com.jobpilot.profile;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CleanResumeTest {
    @Test
    void joinsSpacedHeadingsAndRestoresPoints() {
        String raw = "R A H U L  S I N G H\nT EC H N I C A L S K I L L S\nJava\nE X P E R I E N C E\n"
                + "Java Intern, Adyapan May 2026 – Jun 2026\nBuilt a 6-module system in core Java, with 3 payment\n"
                + "methods using OOP.\nWrote 27 tests.\nP R OJ EC T S\nJobPilot – Assistant | Java, Spring\n"
                + "GitHub: github.com/x/job-pilot\nPulls jobs from 18+ sources.\nE D U C AT I O N\nB.Tech CSE";
        String t = ProfileService.cleanResume(raw);
        assertThat(t).startsWith("RAHUL SINGH\nTECHNICAL SKILLS\nJava\nEXPERIENCE\nJava Intern");
        assertThat(t).contains("\n• Built a 6-module", "\nmethods using OOP.\n• Wrote 27 tests.", "PROJECTS\nJobPilot", "\n• Pulls jobs", "EDUCATION\nB.Tech CSE");
    }
}
