package com.jobpilot.tailor;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Splits resume text into its roles and projects, and picks the ones that best match a job.
 * The cover letter is built from these picked entries, so the local AI only ever rewrites a few
 * lines it can see, instead of the whole resume (where small models mix facts up).
 */
final class ResumeEntries {

    /** One role or project: which section it came from, its title line, and its detail lines. */
    record Entry(boolean experience, String title, String body) {

        String text() {
            return title + "\n" + body;
        }

        /** The title without dates or the "| tech list" part, e.g. "Java Intern, Adyapan". */
        String name() {
            return title.replaceAll("\\s*\\|.*$", "")
                    .replaceAll("\\s*((Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s*)?(19|20)\\d{2}.*$", "").strip();
        }
    }

    private static final Pattern YEAR = Pattern.compile("\\b(19|20)\\d{2}\\b");
    /** A line with only a date or date range: "Jun 2026", "Jul 2026 – Aug 2026", "2025 - Present". */
    static final Pattern DATES_ONLY = Pattern.compile("(?i)\\(?((Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s*)?"
            + "(19|20)\\d{2}(\\s*([–—-]|to)\\s*(((Jan|Feb|Mar|Apr|May|Jun|Jul|Aug|Sep|Oct|Nov|Dec)[a-z]*\\.?\\s*)?(19|20)\\d{2}"
            + "|present|current|now))?\\)?");
    private static final Pattern BULLET =Pattern.compile("^[•\\-–◦▪*·]\\s*");
    private static final Set<String> STOP = Set.of("with", "that", "this", "from", "into", "using", "used", "their",
            "your", "they", "have", "will", "work", "role", "team", "years", "year", "experience", "built", "build",
            "and", "the", "for", "each", "every", "across", "over", "under", "about", "also", "which", "while");

    /** Technology names: they count triple when matching a job, and the letter checker knows them. */
    static final List<String> TECH = List.of("java", "python", "javascript", "typescript", "kotlin", "go", "rust",
            "c++", "spring", "spring boot", "kafka", "docker", "kubernetes", "aws", "gcp", "azure", "react", "angular",
            "node", "mysql", "postgresql", "mongodb", "redis", "h2", "sqlite", "graphql", "grpc", "blockchain", "hibernate",
            "jpa", "junit", "mockito", "playwright", "selenium", "ollama", "llm", "microservices", "terraform", "jenkins",
            "rabbitmq", "elasticsearch", "spark", "hadoop", "tailwind", "thymeleaf", "rest");

    private ResumeEntries() {
    }

    static List<Entry> parse(String resume) {
        List<Entry> out = new ArrayList<>();
        if (resume == null) {
            return out;
        }
        String section = "";
        String title = null;
        StringBuilder body = new StringBuilder();
        boolean exp = false;
        List<String> lines = resume.lines().map(l -> l.replace('\u00A0', ' ').strip()).filter(l -> !l.isEmpty()).toList();
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i);
            String heading = heading(line);
            if (heading != null) {
                title = flush(out, title, body, exp);
                section = heading;
                continue;
            }
            boolean inEntries = section.contains("EXPERIENCE") || section.contains("EMPLOYMENT")
                    || section.contains("INTERNSHIP") || section.contains("PROJECT");
            if (!inEntries) {
                continue;
            }
            boolean bullet = BULLET.matcher(line).find();
            // Title on one line and its dates alone on the next ("Java Intern, Acme" / "May 2026 – Jun 2026"):
            // join them, so the dates line doesn't become a nameless title
            if (!bullet && !YEAR.matcher(line).find() && !isLinkLine(line) && i + 1 < lines.size()
                    && DATES_ONLY.matcher(lines.get(i + 1)).matches()) {
                title = flush(out, title, body, exp);
                title = line + " " + lines.get(++i);
                exp = !section.contains("PROJECT");
                continue;
            }
            if (!bullet && YEAR.matcher(line).find()) {
                title = flush(out, title, body, exp);
                title = line;
                exp = !section.contains("PROJECT");
                continue;
            }
            if (title == null || isLinkLine(line)) {
                continue;
            }
            String text = BULLET.matcher(line).replaceFirst("");
            if (body.length() == 0) {
                body.append(text);
            } else if (body.charAt(body.length() - 1) == '-') {
                body.append(text);
            } else {
                body.append(bullet || endsSentence(body) ? "\n" : " ").append(text);
            }
        }
        flush(out, title, body, exp);
        return out;
    }

    /** The best-matching role first (if any), then the best-matching project; at most 2 entries. */
    static List<Entry> pick(List<Entry> entries, String jobText) {
        String job = nz(jobText).toLowerCase(Locale.ROOT);
        Comparator<Entry> byScore = Comparator.comparingInt((Entry e) -> score(e, job)).reversed();
        List<Entry> out = new ArrayList<>();
        entries.stream().filter(Entry::experience).sorted(byScore).findFirst().ifPresent(out::add);
        entries.stream().filter(e -> !e.experience()).sorted(byScore).findFirst().ifPresent(out::add);
        if (out.size() < 2) {
            entries.stream().filter(e -> !out.contains(e)).sorted(byScore).limit(2 - out.size()).forEach(out::add);
        }
        return out;
    }

    /** Words shared with the job (technologies count triple), plus one point per technology the entry shows. */
    static int score(Entry e, String jobLower) {
        Set<String> words = new HashSet<>();
        for (String w : e.text().toLowerCase(Locale.ROOT).split("[^a-z0-9+#]+")) {
            if (w.length() >= 3 && !STOP.contains(w)) {
                words.add(w);
            }
        }
        int score = 0;
        for (String w : words) {
            boolean tech = TECH.contains(w);
            if (Pattern.compile("\\b" + Pattern.quote(w) + "(s|es)?\\b").matcher(jobLower).find()) {
                score += tech ? 3 : 1;
            }
            if (tech) {
                score += 1; // entries that show more real technology are stronger evidence
            }
        }
        return score;
    }

    /** "E X P E R I E N C E", "Experience", "PROJECTS:" -> upper-case name; null if not a heading. */
    static String heading(String line) {
        String squashed = line.replace(" ", "").replace(":", "");
        boolean spacedCaps = line.matches("([A-Z&] ?){4,}") || line.matches("[A-Z][A-Z &]{3,30}:?");
        String one = "(work|professional|relevant|technical|key|core|personal|academic)?(experience|employment(history)?|internships?|"
                + "projects?|education|skills|certifications?|achievements|awards|honou?rs|summary|profile|objective|publications|"
                + "languages|interests|activities|leadership|courses|coursework)";
        boolean named = squashed.matches("(?i)" + one + "((and|&|/|,)" + one + ")?");
        return spacedCaps || named ? squashed.toUpperCase(Locale.ROOT) : null;
    }

    private static boolean isLinkLine(String line) {
        return line.matches("(?i)^(live|github|demo|code|link|website|github & demo)\\s*:.*");
    }

    private static boolean endsSentence(StringBuilder b) {
        char c = b.charAt(b.length() - 1);
        return c == '.' || c == '!' || c == '?';
    }

    private static String flush(List<Entry> out, String title, StringBuilder body, boolean exp) {
        if (title != null && body.length() > 0) {
            out.add(new Entry(exp, title, body.toString().strip()));
        }
        body.setLength(0);
        return null;
    }

    /**
     * Your resume text with the projects that best match the job moved to the top of each projects section.
     * Every line stays exactly as you wrote it; experience keeps its date order.
     */
    public static String reorderProjects(String resume, String jobText) {
        if (resume == null) {
            return null;
        }
        String job = nz(jobText).toLowerCase(Locale.ROOT);
        List<String> lines = resume.lines().toList();
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < lines.size()) {
            String line = lines.get(i);
            out.append(line).append('\n');
            String h = heading(line.strip());
            i++;
            if (h == null || !h.contains("PROJECT")) {
                continue;
            }
            // this section's lines, until the next heading
            List<String> section = new ArrayList<>();
            while (i < lines.size() && heading(lines.get(i).strip()) == null) {
                section.add(lines.get(i++));
            }
            List<List<String>> blocks = new ArrayList<>();
            List<String> lead = new ArrayList<>();
            for (int k = 0; k < section.size(); k++) {
                String l = section.get(k).strip();
                boolean bullet = BULLET.matcher(l).find();
                boolean startsEntry = !l.isEmpty() && !bullet && !isLinkLine(l)
                        && (YEAR.matcher(l).find() || (k + 1 < section.size() && DATES_ONLY.matcher(section.get(k + 1).strip()).matches())
                            || l.contains("|"));
                if (startsEntry && (blocks.isEmpty() || !blocks.get(blocks.size() - 1).isEmpty())) {
                    blocks.add(new ArrayList<>());
                }
                (blocks.isEmpty() ? lead : blocks.get(blocks.size() - 1)).add(section.get(k));
            }
            blocks.sort(java.util.Comparator.comparingInt((List<String> b) -> -score(new Entry(false, b.get(0).strip(), String.join("\n", b)), job)));
            lead.forEach(l -> out.append(l).append('\n'));
            for (List<String> b : blocks) {
                b.forEach(l -> out.append(l).append('\n'));
            }
        }
        return out.toString();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }
}
