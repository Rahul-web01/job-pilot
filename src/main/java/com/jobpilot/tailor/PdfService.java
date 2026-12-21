package com.jobpilot.tailor;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;

import org.jsoup.Jsoup;
import org.jsoup.helper.W3CDom;
import org.springframework.stereotype.Service;
import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.openhtmltopdf.pdfboxout.PdfRendererBuilder;

/** Builds the tailored resume and cover letter PDFs for one job, in ./data/applications/<job id>/. */
@Service
public class PdfService {

    public static final String RESUME = "resume.pdf";
    public static final String COVER_LETTER = "cover-letter.pdf";

    private final TemplateEngine templates;
    private final ProfileService profiles;

    public PdfService(TemplateEngine templates, ProfileService profiles) {
        this.templates = templates;
        this.profiles = profiles;
    }

    public Path dir(Job job) {
        return profiles.dataDir().resolve("applications").resolve(String.valueOf(job.getId()));
    }

    public Path file(Job job, String name) {
        Path p = dir(job).resolve(name);
        return Files.exists(p) ? p : null;
    }

    /** File name a recruiter sees, e.g. "Asha-Verma-Resume-Stripe.pdf". */
    public static String niceName(Profile p, Job job, String kind) {
        String base = (p.getFullName().isBlank() ? "My" : p.getFullName()) + " " + kind + " " + job.getCompany();
        return base.replaceAll("[^A-Za-z0-9]+", "-").replaceAll("(^-|-$)", "") + ".pdf";
    }

    private static final java.util.regex.Pattern LINK = java.util.regex.Pattern.compile(
            "(?i)\\b((?:https?://)?(?:www\\.)?(?:github\\.com/[\\w./#-]+|linkedin\\.com/[\\w./-]+|[\\w-]+(?:\\.[\\w-]+)*\\.(?:vercel\\.app|onrender\\.com|netlify\\.app|github\\.io|herokuapp\\.com)(?:/[\\w./#-]*)?))");

    /** HTML-escaped text with project / profile links made clickable (shown without https://). */
    public static String linkify(String text) {
        String safe = org.springframework.web.util.HtmlUtils.htmlEscape(text == null ? "" : text);
        // "GitHub: Rahul-web01/Repo" (no domain) also points at GitHub
        safe = safe.replaceAll("(GitHub:\\s*)(?!github\\.com)([\\w-]+/[\\w.-]+)", "$1github.com/$2");
        var m = LINK.matcher(safe);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String shown = m.group(1).replaceFirst("(?i)^https?://", "").replaceAll("[.,;]$", "");
            String tail = m.group(1).substring(m.group(1).replaceAll("[.,;]$", "").length());
            m.appendReplacement(out, java.util.regex.Matcher.quoteReplacement(
                    "<a href=\"https://" + shown + "\">" + shown + "</a>" + tail));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Your own summary section, as one paragraph (for the general resume). */
    static String ownSummary(String resume) {
        StringBuilder out = new StringBuilder();
        boolean in = false;
        for (String line : (resume == null ? "" : resume).split("\\R")) {
            String l = line.strip();
            if (HEADING.matcher(l).matches()) {
                if (in) break;
                String h = l.toLowerCase(Locale.ROOT);
                in = h.contains("summary") || h.contains("profile") || h.contains("objective") || h.contains("about me");
                continue;
            }
            if (in && !l.isEmpty()) out.append(out.length() > 0 ? " " : "").append(l);
        }
        return out.toString();
    }

    /** Your general resume (not for one job) in the standard layout, from your resume text. */
    public byte[] generalResume(Profile profile) throws IOException {
        Job general = new Job();
        general.setTitle("");
        general.setTailoredSummary(ownSummary(profile.getResumeText()));
        Context ctx = new Context(Locale.ENGLISH);
        ctx.setVariable("p", profile);
        ctx.setVariable("job", general);
        ctx.setVariable("skills", Profile.lines(profile.getSkills()).stream().map(PdfService::prettySkill).toList());
        List<Line> lines = body(profile.getResumeText(), profile, true, "");
        ctx.setVariable("lk", (java.util.function.Function<String, String>) PdfService::linkify);
        ctx.setVariable("body", lines);
        ctx.setVariable("ownSkills", lines.stream().anyMatch(l -> l.heading() && l.text().toLowerCase(Locale.ROOT).contains("skill")));
        Path tmp = Files.createTempFile("resume", ".pdf");
        try {
            render(templates.process("pdf/resume", ctx), tmp);
            return Files.readAllBytes(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    public void writeAll(Job job, Profile profile) throws IOException {
        Files.createDirectories(dir(job));
        Context ctx = new Context(Locale.ENGLISH);
        ctx.setVariable("p", profile);
        ctx.setVariable("job", job);
        ctx.setVariable("skills", orderedSkills(job, profile));
        boolean tailored = profile.isTailoredResume() && profile.getResumeText() != null && !profile.getResumeText().isBlank();
        String text = tailored ? ResumeEntries.reorderProjects(profile.getResumeText(), job.getTitle() + " " + job.getDescription())
                : profile.getResumeText();
        List<Line> lines = body(text, profile, tailored, (job.getTitle() + " " + job.getDescription()).toLowerCase(Locale.ROOT));
        ctx.setVariable("lk", (java.util.function.Function<String, String>) PdfService::linkify);
        ctx.setVariable("body", lines);
        // the flat skills list only when your resume has no skills section of its own
        ctx.setVariable("ownSkills", lines.stream().anyMatch(l -> l.heading() && l.text().toLowerCase(Locale.ROOT).contains("skill")));
        ctx.setVariable("coverParagraphs", paragraphs(job.getCoverLetter()));
        ctx.setVariable("today", java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy", Locale.ENGLISH)));
        // tailored: built from your resume text for this job; otherwise your own PDF goes out unchanged
        writeResume(templates.process("pdf/resume", ctx), tailored ? null : profiles.originalResumePdf(), dir(job).resolve(RESUME));
        render(templates.process("pdf/cover-letter", ctx), dir(job).resolve(COVER_LETTER));
    }

    /**
     * Your own uploaded PDF goes out as-is: it keeps your layout and only says what you wrote.
     * Without one, the resume is built from your pasted text.
     */
    static void writeResume(String html, Path originalPdf, Path target) throws IOException {
        if (originalPdf != null) {
            Files.copy(originalPdf, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } else {
            render(html, target);
        }
    }

    /** Skills this job asks for first, then the rest of your skills. */
    private static List<String> orderedSkills(Job job, Profile profile) {
        var set = new LinkedHashSet<String>();
        set.addAll(Profile.lines(job.getMatchedSkills()));
        set.addAll(Profile.lines(profile.getSkills()));
        return set.stream().map(PdfService::prettySkill).toList();
    }

    private static final java.util.Map<String, String> SKILL_NAMES = java.util.Map.ofEntries(
            java.util.Map.entry("aws", "AWS"), java.util.Map.entry("gcp", "GCP"), java.util.Map.entry("sql", "SQL"),
            java.util.Map.entry("api", "API"), java.util.Map.entry("rest api", "REST API"),
            java.util.Map.entry("rest apis", "REST APIs"), java.util.Map.entry("mysql", "MySQL"),
            java.util.Map.entry("postgresql", "PostgreSQL"), java.util.Map.entry("mongodb", "MongoDB"),
            java.util.Map.entry("javascript", "JavaScript"), java.util.Map.entry("typescript", "TypeScript"),
            java.util.Map.entry("node.js", "Node.js"), java.util.Map.entry("nodejs", "Node.js"),
            java.util.Map.entry("html", "HTML"), java.util.Map.entry("css", "CSS"), java.util.Map.entry("ci/cd", "CI/CD"),
            java.util.Map.entry("dsa", "DSA"), java.util.Map.entry("oop", "OOP"), java.util.Map.entry("jpa", "JPA"),
            java.util.Map.entry("graphql", "GraphQL"), java.util.Map.entry("redis", "Redis"),
            java.util.Map.entry("kubernetes", "Kubernetes"), java.util.Map.entry("github", "GitHub"));

    static String prettySkill(String s) {
        String key = s.toLowerCase(Locale.ROOT).trim();
        if (SKILL_NAMES.containsKey(key)) {
            return SKILL_NAMES.get(key);
        }
        StringBuilder out = new StringBuilder();
        for (String w : key.split(" ")) {
            if (!w.isEmpty()) {
                out.append(out.length() > 0 ? " " : "").append(Character.toUpperCase(w.charAt(0))).append(w.substring(1));
            }
        }
        return out.toString();
    }

    /** One rendered line of the resume body: a section heading or a normal line. */
    public record Line(String text, boolean heading, boolean title, boolean bullet, String right, String label) {
        public Line(String text, boolean heading) {
            this(text, heading, false, false, null, null);
        }

        public Line(String text, boolean heading, boolean title, boolean bullet) {
            this(text, heading, title, bullet, null, null);
        }
    }

    /** "Java Intern | Acme | Jul 2026 – Aug 2026" → left "Java Intern | Acme", dates on the right (the usual resume layout). */
    static Line titleLine(String text) {
        String[] parts = text.split("\\s+\\|\\s+");
        if (parts.length >= 2 && parts[parts.length - 1].matches(".*\\b(19|20)\\d{2}\\b.*") && parts[parts.length - 1].length() <= 40) {
            return new Line(String.join(" | ", java.util.Arrays.copyOf(parts, parts.length - 1)), false, true, false,
                    parts[parts.length - 1], null);
        }
        return new Line(text, false, true, false, null, null);
    }

    /** "Backend: Spring Boot, Kafka, MySQL" with the skills this job names moved to the front of the line. */
    static Line skillLine(String text, String jobLower) {
        int colon = text.indexOf(':');
        if (colon <= 0 || colon > 40) {
            return new Line(text, false);
        }
        List<String> items = java.util.Arrays.stream(text.substring(colon + 1).split(",")).map(String::strip).filter(x -> !x.isEmpty()).toList();
        List<String> sorted = new ArrayList<>(items);
        sorted.sort(java.util.Comparator.comparingInt(x -> jobLower.contains(x.toLowerCase(Locale.ROOT)) ? 0 : 1));
        return new Line(String.join(", ", sorted), false, false, false, null, text.substring(0, colon + 1));
    }

    private static final String HEADING_WORDS = "(work |professional |relevant |technical |key |core |academic |personal )?(experience|employment( history)?|projects?|"
            + "education|skills|certifications?|achievements|awards|internships?|publications|languages|interests|hobbies|activities|"
            + "extra-?curricular( activities)?|positions of responsibility|leadership|volunteering|courses|coursework|summary|profile|"
            + "objective|career objective|about me|honou?rs)";
    /** "Experience", "TECHNICAL SKILLS", and pairs like "Certifications and Achievements" or "Awards & Honours". */
    private static final java.util.regex.Pattern HEADING = java.util.regex.Pattern.compile(
            "(?i)^" + HEADING_WORDS + "(\\s*(and|&|/|,)\\s*" + HEADING_WORDS + ")?\\s*:?$");

    /**
     * Your resume text, without its own name/contact header (the PDF has its own), with
     * section headings detected so they can be styled.
     */
    static List<Line> body(String text, Profile p) {
        return body(text, p, false);
    }

    /**
     * With {@code tailored}: everything above your first section heading (name, title, contact lines) is left out
     * because the PDF has its own header; your own summary and skills sections are replaced by the tailored ones;
     * lines your PDF's text wrapped are joined back; entry titles ("Java Intern | Acme | 2026") and bullets are marked.
     */
    static List<Line> body(String text, Profile p, boolean tailored) {
        return body(text, p, tailored, "");
    }

    static List<Line> body(String text, Profile p, boolean tailored, String jobLower) {
        List<Line> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        List<String> lines = text.lines().map(l -> l.replace('\u00A0', ' ').strip()).toList();
        int i = 0;
        if (tailored) {
            while (i < lines.size() && !HEADING.matcher(lines.get(i)).matches()) {
                i++;
            }
            if (i == lines.size()) {
                i = 0;
            }
        } else {
            while (i < lines.size() && i < 6 && isHeaderLine(lines.get(i), p)) {
                i++;
            }
        }
        boolean skipping = false;
        boolean entries = false;
        boolean skills = false;
        boolean listed = false;
        for (; i < lines.size(); i++) {
            String l = lines.get(i);
            if (l.isEmpty()) {
                continue;
            }
            boolean heading = HEADING.matcher(l).matches();
            if (heading) {
                String h = l.toLowerCase(Locale.ROOT);
                // your own summary is replaced by the one written for this job; your skills section stays (grouped
                // by category, as recruiters and ATS expect) with this job's skills first on each line
                skipping = tailored && (h.contains("summary") || h.contains("profile") || h.contains("objective") || h.contains("about me"));
                skills = h.contains("skills");
                listed = h.contains("certif") || h.contains("achiev") || h.contains("award") || h.contains("honor") || h.contains("honour");
                entries = h.contains("experience") || h.contains("project") || h.contains("internship") || h.contains("employment");
                if (!skipping) out.add(new Line(l, true));
                continue;
            }
            if (skipping) {
                continue;
            }
            boolean bulletMark = l.matches("^[•\\-–◦▪*·]\\s*.*");
            String clean = l.replaceFirst("^[•\\-–◦▪*·]\\s*", "");
            // "Live: … | GitHub: …" under an entry: its own plain line, never a title, bullet or continuation
            boolean linkLine = clean.matches("(?i)^(live|github|demo|links?|code|repo|website|portfolio)\\b[^:]{0,12}:.*");
            if (tailored && linkLine) {
                out.add(new Line(clean, false, false, false));
                continue;
            }
            boolean title = tailored && !bulletMark && !listed && (clean.contains(" | ") || ResumeEntries.DATES_ONLY.matcher(clean).find() && clean.length() < 110)
                    && clean.length() < 140 && !clean.endsWith(".");
            if (tailored && !out.isEmpty() && !bulletMark && !title) {
                Line prev = out.get(out.size() - 1);
                // the PDF's text broke a long line: join it to the line before
                boolean link = !skills && prev.text().endsWith(":") && clean.matches("(?i)^(https?://)?[a-z0-9.-]+\\.[a-z]{2,}(/\\S*)?$");
                // in certification / award lists every line is its own item unless it clearly continues the one before
                boolean continues = !listed || !Character.isUpperCase(clean.charAt(0));
                if (!skills && continues && !prev.heading() && !prev.title() && (link || prev.text().length() > 60 && !prev.text().matches(".*[.:;!?)]$"))) {
                    out.set(out.size() - 1, new Line(prev.text() + " " + clean, false, false, prev.bullet(), prev.right(), prev.label()));
                    continue;
                }
            }
            if (tailored && skills && !bulletMark) {
                out.add(skillLine(clean, jobLower));
            } else if (title) {
                out.add(titleLine(clean));
            } else {
                out.add(new Line(clean, false, false, tailored && (entries || listed)));
            }
        }
        return out;
    }

    private static boolean isHeaderLine(String l, Profile p) {
        String low = l.toLowerCase(Locale.ROOT);
        return l.isEmpty()
                || (!p.getFullName().isBlank() && low.equals(p.getFullName().toLowerCase(Locale.ROOT)))
                || low.contains("@")
                || low.contains("linkedin.com")
                || low.contains("github.com")
                || l.replaceAll("[^0-9]", "").length() >= 10;
    }

    private static List<String> paragraphs(String text) {
        if (text == null) {
            return List.of();
        }
        return List.of(text.split("\\n\\s*\\n")).stream().map(String::strip).filter(s -> !s.isEmpty()).toList();
    }

    private static final String NOWRAP = "<span style=\"white-space: nowrap\">%s</span>";

    /** The built-in PDF fonts have no arrows or check marks; swap them for characters they do have. */
    static String pdfSafe(String html) {
        return html.replace("→", NOWRAP.formatted("-&gt;")).replace("←", NOWRAP.formatted("&lt;-"))
                .replace("⇒", NOWRAP.formatted("=&gt;")).replace("✓", "+").replace("✔", "+");
    }

    private static void render(String html, Path target) throws IOException {
        var doc = new W3CDom().fromJsoup(Jsoup.parse(pdfSafe(html)));
        try (OutputStream os = Files.newOutputStream(target)) {
            new PdfRendererBuilder()
                    .useFastMode()
                    .withW3cDocument(doc, null)
                    .toStream(os)
                    .run();
        }
    }
}
