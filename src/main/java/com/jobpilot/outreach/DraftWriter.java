package com.jobpilot.outreach;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Writes a cold email that is specific to one company and one role, without the AI:
 * what the company does (from the job post or its website), what the role asks for, and the resume project or
 * internship that matches it best. Openings, closings and subjects vary per company so no two emails read the same.
 * Everything comes from the job post and the resume: nothing is invented.
 */
public final class DraftWriter {

    private DraftWriter() {
    }

    private static final Set<String> STOP = Set.of("the", "and", "for", "with", "you", "your", "our", "are", "will", "have",
            "from", "this", "that", "into", "using", "about", "able", "work", "team", "role", "years", "year", "experience",
            "strong", "good", "knowledge", "skills", "who", "all", "can", "per", "across", "each", "more", "than", "built",
            "developed", "user", "users", "used", "use", "new", "one", "two", "its", "his", "her", "their", "they", "them");
    /** A "company website" description that is really a job board's (the job was posted there, not on the company's site). */
    static final Pattern JOB_BOARD_TEXT = Pattern.compile("(?i)\\b(job (search|board|vacanc\\w*|portal|listings?)|vacancies|find (a |your )?(dream )?jobs?|latest jobs|jobs? in india|remote jobs|hiring platform|apply (for|to) jobs)\\b");
    private static final Pattern RESUME_SECTION = Pattern.compile("(?i)^(experience|work experience|internships?|projects?|professional experience)\\s*:?$");
    private static final Pattern OTHER_SECTION = Pattern.compile("(?i)^(education|certifications?|achievements?|awards?|skills|technical skills|summary|languages|interests|hobbies)\\s*:?$");
    private static final java.util.Map<String, String> CASE = java.util.Map.ofEntries(
            java.util.Map.entry("javascript", "JavaScript"), java.util.Map.entry("typescript", "TypeScript"),
            java.util.Map.entry("node.js", "Node.js"), java.util.Map.entry("nodejs", "Node.js"), java.util.Map.entry("mysql", "MySQL"),
            java.util.Map.entry("postgresql", "PostgreSQL"), java.util.Map.entry("mongodb", "MongoDB"), java.util.Map.entry("sql", "SQL"),
            java.util.Map.entry("rest api", "REST APIs"), java.util.Map.entry("rest apis", "REST APIs"), java.util.Map.entry("html", "HTML"),
            java.util.Map.entry("css", "CSS"), java.util.Map.entry("aws", "AWS"), java.util.Map.entry("git", "Git"),
            java.util.Map.entry("github", "GitHub"), java.util.Map.entry("jpa", "JPA"), java.util.Map.entry("dsa", "DSA"),
            java.util.Map.entry("oop", "OOP"), java.util.Map.entry("api", "API"), java.util.Map.entry("ci/cd", "CI/CD"));

    static String pretty(String skill) {
        String s = skill.strip();
        String known = CASE.get(s.toLowerCase(Locale.ROOT));
        if (known != null) {
            return known;
        }
        return s.equals(s.toLowerCase(Locale.ROOT)) && !s.isEmpty() ? Character.toUpperCase(s.charAt(0)) + s.substring(1) : s;
    }

    private static final Pattern WORD = Pattern.compile("[a-z][a-z0-9+#.]{1,}");
    private static final Pattern PAST_VERB = Pattern.compile("^(?:[A-Z][a-z]+ed|Built|Wrote|Led|Ran|Made|Shipped|Drew|Won|Set|Took)\\b");

    /** The middle of the email (between greeting and signature). */
    static String middle(Job job, Profile p, String companyAbout) {
        if ("directory".equals(job.getSource())) {
            return openApplication(job, p, companyAbout);
        }
        int v = variant(job);
        String company = job.getCompany();
        String title = job.getTitle();
        boolean applied = job.getFormAppliedAt() != null;
        String jd = job.getTitle() + "\n" + (job.getDescription() == null ? "" : job.getDescription());

        String opening = switch (v) {
            case 0 -> applied ? "I've applied for the " + title + " role at " + company + " and wanted to introduce myself directly."
                    : "I'd like to be considered for the " + title + " role at " + company + ".";
            case 1 -> applied ? "My application for " + company + "'s " + title + " opening is in, and I wanted to put a face to it."
                    : "I came across the " + title + " opening at " + company + " and wanted to reach out directly.";
            default -> applied ? "I recently applied for the " + title + " position at " + company + ", and I'm writing to say why I think I'd be a good fit."
                    : "I'm writing about the " + title + " position at " + company + ".";
        };
        String why = companyLine(company, jd, companyAbout);
        List<String> skills = sharedSkills(jd, p, 3);
        String asks = skills.size() >= 2 ? "The role asks for " + join(skills) + ", which is exactly what I've been building with." : "";
        String proof = proof(p.getResumeText(), jd);
        String closing = switch (v) {
            case 0 -> "My resume is attached. Would you be open to a short call, or to passing it to the hiring manager for this role?";
            case 1 -> "I've attached my resume and a cover letter. If it looks like a fit, I'd really value a chance to talk.";
            default -> "My resume is attached, and I'm happy to do a technical round or a take-home task whenever it suits you.";
        };
        StringBuilder first = new StringBuilder(opening);
        if (!why.isEmpty()) {
            first.append(' ').append(why);
        }
        StringBuilder second = new StringBuilder();
        if (!asks.isEmpty()) {
            second.append(asks);
        }
        if (!proof.isEmpty()) {
            // with nothing before it, "For example" has nothing to be an example of
            second.append(second.isEmpty() ? proof.replaceFirst("^For example[,:]? ?", "Most relevant to this role: ") : " " + proof);
        }
        return first + (second.isEmpty() ? "" : "\n\n" + second) + "\n\n" + closing;
    }

    static String subject(Job job, Profile p) {
        String name = p.getFullName() == null ? "" : p.getFullName().strip();
        if ("directory".equals(job.getSource())) {
            List<String> top = Profile.lines(p.getSkills()).stream().limit(2).map(DraftWriter::pretty).toList();
            return switch (variant(job)) {
                case 0 -> "Fresher software engineer interested in " + job.getCompany() + (name.isEmpty() ? "" : " – " + name);
                case 1 -> (name.isEmpty() ? "" : name + ": ") + "entry-level " + String.join(" / ", top) + " developer for " + job.getCompany();
                default -> "Open application: software engineering roles at " + job.getCompany();
            };
        }
        List<String> skills = sharedSkills(job.getTitle() + "\n" + job.getDescription(), p, 2);
        return switch (variant(job)) {
            case 0 -> job.getTitle() + " at " + job.getCompany() + (name.isEmpty() ? "" : " – " + name);
            case 1 -> (name.isEmpty() ? "" : name + ": ") + job.getTitle() + (skills.size() == 2 ? " (" + skills.get(0) + ", " + skills.get(1) + ")" : "");
            default -> "Application for " + job.getTitle() + (name.isEmpty() ? "" : " – " + name);
        };
    }

    /** An open application to a company with no job post: what they build, what you work with, your closest project. */
    static String openApplication(Job job, Profile p, String about) {
        String company = job.getCompany();
        String what = about != null && about.strip().length() >= 10 && !JOB_BOARD_TEXT.matcher(about).find()
                ? about.strip().replaceAll("[.!]+$", "") : "";
        String opening = switch (variant(job)) {
            case 0 -> "I'm a fresher software engineer, and I'm writing to ask whether " + company + " has any entry-level or internship openings in engineering.";
            case 1 -> "I'd love to start my career at " + company + ", and wanted to ask if you're open to hiring a fresher software engineer.";
            default -> "I'm reaching out to see whether " + company + " might have room for an entry-level developer, now or in the coming months.";
        };
        String why = what.isEmpty() ? "" : " " + company + "'s work (" + what + ") is the kind of product I want to build.";
        List<String> mine = Profile.lines(p.getSkills()).stream().limit(4).map(DraftWriter::pretty).toList();
        String skills = mine.size() >= 2 ? "I work mostly with " + join(mine) + "." : "";
        String proof = proof(p.getResumeText(), (job.getDescription() == null ? "" : job.getDescription()) + " software backend api apis web app java spring boot rest microservices tests");
        String second = (skills + " " + proof.replaceFirst("^For example[,:]? ?", "Recently, ")).strip();
        return opening + why + (second.isEmpty() ? "" : "\n\n" + second)
                + "\n\nI've attached my resume. If there's a fit now or later, I'd be grateful for a short conversation, or for a pointer to the right person.";
    }

    /** One of 3 styles, fixed per company and role (so a redraft keeps the same voice). */
    static int variant(Job job) {
        return Math.floorMod((job.getCompany() + "|" + job.getTitle()).hashCode(), 3);
    }

    /** A sentence about what the company does: from the job post ("Acme is a…"), or its website's own description. */
    static String companyLine(String company, String jd, String about) {
        if (company != null && !company.isBlank() && jd != null) {
            Matcher m = Pattern.compile("(?i)\\b" + Pattern.quote(company.strip())
                    + "\\b\\s+(is|are|builds|helps|provides|offers|develops|creates|enables|powers|makes|delivers)\\b([^.\\n]{12,170})[.\\n]").matcher(jd);
            if (m.find()) {
                return "I read that " + company.strip() + " " + m.group(1).toLowerCase(Locale.ROOT) + " " + m.group(2).strip()
                        .replaceAll("\\s+", " ") + ", and that's the kind of product I'd like to work on.";
            }
        }
        if (about != null && about.strip().length() >= 15 && !JOB_BOARD_TEXT.matcher(about).find()) {
            String a = about.strip().replaceAll("\\s+", " ");
            if (a.length() > 120) {
                a = a.substring(0, a.lastIndexOf(' ', 120) > 0 ? a.lastIndexOf(' ', 120) : 120) + "…";
            }
            a = a.replaceAll("[.!]+$", "");
            return "What " + company + " is doing (\"" + a + "\") is the kind of work I'd like to be part of.";
        }
        return "";
    }

    /** Your skills that the job post mentions, in the order the post mentions them. */
    static List<String> sharedSkills(String jd, Profile p, int max) {
        String text = jd == null ? "" : jd.toLowerCase(Locale.ROOT);
        List<String> found = new ArrayList<>();
        for (String s : Profile.lines(p.getSkills())) {
            String k = s.toLowerCase(Locale.ROOT).strip();
            int at = indexOfWord(text, k);
            if (!k.isEmpty() && at >= 0) {
                found.add(at + "\u0000" + pretty(s));
            }
        }
        return found.stream().sorted(Comparator.comparingInt(x -> Integer.parseInt(x.substring(0, x.indexOf('\u0000')))))
                .map(x -> x.substring(x.indexOf('\u0000') + 1)).distinct().limit(max).toList();
    }

    /** The resume bullet that overlaps most with the job post, phrased as one sentence about you. */
    public static String proof(String resume, String jd) {
        if (resume == null || jd == null) {
            return "";
        }
        Set<String> jdWords = words(jd);
        String header = "";
        String best = "";
        String bestHeader = "";
        int bestScore = 1; // at least 2 shared words
        boolean inWork = false; // only Experience and Projects count: not education, certificates or awards
        for (String raw : resume.split("\n")) {
            String line = raw.strip();
            if (line.isEmpty()) {
                continue;
            }
            if (RESUME_SECTION.matcher(line).matches()) {
                inWork = true;
                continue;
            }
            if (OTHER_SECTION.matcher(line).matches()) {
                inWork = false;
                continue;
            }
            if (!inWork) {
                continue;
            }
            if (!line.startsWith("•") && !line.startsWith("-")) {
                boolean linkLine = line.matches("(?i)^(live|github|demo|github & demo|link|links)\\b.*") || line.contains("http");
                if (!linkLine && (line.contains(" – ") || line.contains(" | "))) {
                    header = line;
                }
                continue;
            }
            String bullet = line.replaceFirst("^[•\\-]\\s*", "");
            Set<String> w = words(bullet);
            w.retainAll(jdWords);
            if (w.size() > bestScore) {
                bestScore = w.size();
                best = bullet;
                bestHeader = header;
            }
        }
        if (best.isEmpty()) {
            return "";
        }
        String clause = shorten(best);
        String where = where(bestHeader);
        if (PAST_VERB.matcher(clause).find()) {
            return "For example, " + (where.isEmpty() ? "" : where + ", ") + "I " + Character.toLowerCase(clause.charAt(0)) + clause.substring(1) + ".";
        }
        String lower = Character.toLowerCase(clause.charAt(0)) + clause.substring(1);
        if (where.startsWith("in my project ")) {
            return "For example, my project " + where.substring("in my project ".length()) + " " + lower + ".";
        }
        return "For example" + (where.isEmpty() ? "" : ", " + where) + ": " + clause + ".";
    }

    /** "Java Full Stack Intern, Adyapan – …" → "during my internship at Adyapan"; "JobPilot – Private AI…" → "in my project JobPilot". */
    static String where(String header) {
        if (header == null || header.isBlank()) {
            return "";
        }
        String h = header.split(" \\| ")[0].strip();
        Matcher intern = Pattern.compile("(?i)intern[^,]*,\\s*([^–|]+)").matcher(h);
        if (intern.find()) {
            return "during my internship at " + intern.group(1).strip();
        }
        String name = h.split(" – ")[0].strip();
        return name.length() > 40 ? "" : "in my project " + name;
    }

    private static String shorten(String bullet) {
        String s = bullet.strip().replaceAll("\\s+", " ");
        int cut = s.length();
        for (String stop : new String[] { "; ", " (", ", with ", ", using " }) {
            int i = s.indexOf(stop);
            if (i > 40 && i < cut) {
                cut = i;
            }
        }
        s = s.substring(0, cut);
        if (s.length() > 190) {
            s = s.substring(0, s.lastIndexOf(' ', 190));
        }
        return s.replaceAll("[.,;:]+$", "");
    }

    private static Set<String> words(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) {
            String w = m.group().replaceAll("[.]+$", "");
            if (w.length() > 2 && !STOP.contains(w)) {
                out.add(w);
            }
        }
        return out;
    }

    private static int indexOfWord(String text, String word) {
        Matcher m = Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + "(?![a-z0-9])").matcher(text);
        return m.find() ? m.start() : -1;
    }

    private static String join(List<String> items) {
        if (items.size() <= 1) {
            return String.join("", items);
        }
        return String.join(", ", items.subList(0, items.size() - 1)) + " and " + items.get(items.size() - 1);
    }
}
