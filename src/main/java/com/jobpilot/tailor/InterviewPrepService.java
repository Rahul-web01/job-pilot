package com.jobpilot.tailor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.SkillVocabulary;

/**
 * Interview prep for one job: likely questions with answer hints drawn from your own resume, questions to ask them,
 * and the job's technical topics to revise (each with where you've used it, or a free place to learn it).
 * The questions come from your local AI; the topics need no AI, so they're there even if Ollama is off.
 */
@Service
public class InterviewPrepService {

    private static final Logger log = LoggerFactory.getLogger(InterviewPrepService.class);
    static final String FILE = "interview-prep.txt";

    public record Question(String question, String hint) {
    }

    public record Topic(String skill, boolean youHaveIt, String yourProof, String learnUrl) {
    }

    public record Prep(List<Question> questions, List<String> askThem, List<Topic> topics, String state) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final OllamaClient ollama;
    private final PdfService pdfs;
    /** job id -> "running" or an error message, while or after preparing */
    private final Map<Long, String> states = new ConcurrentHashMap<>();

    public InterviewPrepService(JobRepository jobs, ProfileService profiles, OllamaClient ollama, PdfService pdfs) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.ollama = ollama;
        this.pdfs = pdfs;
    }

    public boolean running(long jobId) {
        return "running".equals(states.get(jobId));
    }

    public void startInBackground(long jobId) {
        if ("running".equals(states.put(jobId, "running"))) return; // already being written
        Thread.ofVirtual().name("interview-prep-" + jobId).start(() -> {
            try {
                Job job = jobs.findById(jobId).orElseThrow();
                Profile p = profiles.get();
                String answer = ollama.generate(p, prompt(job, p), 1400);
                Path dir = pdfs.dir(job);
                Files.createDirectories(dir);
                Files.writeString(dir.resolve(FILE), answer, StandardCharsets.UTF_8);
                states.remove(jobId);
            } catch (Exception e) {
                log.warn("Interview prep for job {} failed: {}", jobId, e.getMessage());
                states.put(jobId, "Couldn't write the questions: " + (e.getMessage() == null ? "Ollama didn't answer" : e.getMessage())
                        + ". Is Ollama running? The topics below don't need it.");
            }
        });
    }

    static String prompt(Job job, Profile p) {
        String jd = job.getDescription() == null ? "" : job.getDescription();
        String resume = p.getResumeText() == null ? "" : p.getResumeText();
        return "You are preparing a fresher for a job interview.\n\nJOB: " + job.getTitle() + " at " + job.getCompany() + "\n"
                + jd.substring(0, Math.min(jd.length(), 3500)) + "\n\nCANDIDATE RESUME:\n" + resume.substring(0, Math.min(resume.length(), 3000))
                + "\n\nWrite 10 questions this interviewer is likely to ask: technical ones about this job's skills, one about a project on"
                + " the resume, and 2 behavioural ones. After each question write a short answer hint (1-2 sentences) that uses only facts"
                + " from the resume; if the resume has nothing for it, say what to revise instead. Never invent experience.\n"
                + "Then write 4 good questions the candidate can ask the interviewer.\n\nUse exactly this format, nothing else:\n"
                + "Q: question\nA: hint\n...\nASK: question to ask them\n";
    }

    public Prep prep(Job job) {
        Profile p = profiles.get();
        List<Question> qs = new ArrayList<>();
        List<String> ask = new ArrayList<>();
        Path dir = pdfs.dir(job);
        Path file = dir == null ? null : dir.resolve(FILE);
        if (file != null && Files.isRegularFile(file)) {
            try {
                parse(Files.readString(file, StandardCharsets.UTF_8), qs, ask);
            } catch (IOException e) {
                log.warn("Reading interview prep for job {} failed: {}", job.getId(), e.getMessage());
            }
        }
        String yours = (p.getSkills() == null ? "" : p.getSkills()) + "\n" + (p.getResumeText() == null ? "" : p.getResumeText());
        List<Topic> topics = new ArrayList<>();
        for (SkillVocabulary.Skill sk : SkillVocabulary.in(job.getTitle() + "\n" + job.getDescription())) {
            boolean have = SkillVocabulary.mentioned(yours, sk);
            String proof = have ? resumeLine(p.getResumeText(), sk) : "";
            topics.add(new Topic(sk.name(), have, proof == null ? "" : proof, sk.learnUrl()));
        }
        String state = states.get(job.getId());
        return new Prep(qs, ask, topics, state);
    }

    /** The shortest resume line (a bullet, not a skills list) that mentions the skill: what to be ready to explain. */
    static String resumeLine(String resume, SkillVocabulary.Skill sk) {
        if (resume == null) return "";
        return java.util.Arrays.stream(resume.split("\\R|(?<=[.;])\\s+(?=[A-Z])"))
                .map(l -> l.strip().replaceFirst("^[•▪◦●\\-*–]+\\s*", ""))
                // a sentence about your work: not "Languages: Java, SQL", a "Role | Java | Spring" header or a wrapped fragment
                .filter(l -> l.length() >= 40 && l.length() <= 260 && l.split(",").length < 4 && !l.contains("|")
                        && !l.matches("^[A-Za-z &/]{2,30}:.*") && Character.isUpperCase(l.charAt(0)))
                .filter(l -> SkillVocabulary.mentioned(l, sk))
                .min(java.util.Comparator.comparingInt(String::length)).orElse("");
    }

    static void parse(String text, List<Question> qs, List<String> ask) {
        String q = null;
        for (String raw : text.split("\\R")) {
            String line = raw.strip().replaceFirst("^[-*\\d.)\\s]+(?=(Q|A|ASK)\\s*:)", "").replace("**", "");
            if (line.regionMatches(true, 0, "ASK:", 0, 4)) {
                if (q != null) { qs.add(new Question(q, "")); q = null; }
                if (line.length() > 4) ask.add(line.substring(4).strip());
            } else if (line.regionMatches(true, 0, "Q:", 0, 2)) {
                if (q != null) qs.add(new Question(q, ""));
                q = line.substring(2).strip();
            } else if (line.regionMatches(true, 0, "A:", 0, 2) && q != null) {
                qs.add(new Question(q, line.substring(2).strip()));
                q = null;
            }
        }
        if (q != null) qs.add(new Question(q, ""));
    }
}
