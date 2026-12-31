package com.jobpilot.profile;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The first job or internship on your resume, for hiring sites (Workday) that ask for it box by box:
 * "Java Full Stack Intern, Adyapan – Employee Management System Jul 2026 – Aug 2026" plus its bullet points.
 */
public record ResumeExperience(String title, String company, int fromMonth, int fromYear, int toMonth, int toYear,
        boolean current, String description) {

    private static final String MONTH = "(jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\\.?";
    private static final Pattern DATES = Pattern.compile("(?i)" + MONTH + "\\s+(\\d{4})\\s*[–—-]+\\s*(?:" + MONTH + "\\s+(\\d{4})|(present|current|now|till date))");
    private static final Pattern SECTION = Pattern.compile("(?im)^\\s*(work |professional )?(experience|internships?)\\s*:?\\s*$");
    private static final Pattern NEXT_SECTION = Pattern.compile("(?im)^\\s*(projects?|education|skills|technical skills|certifications?|achievements|awards|publications)\\s*:?\\s*$");

    /** Null when the resume has no experience section with a dated entry. */
    public static ResumeExperience from(String resume) {
        if (resume == null || resume.isBlank()) return null;
        resume = resume.replace('\u00a0', ' ').replace('\u2007', ' ').replace('\u202f', ' '); // PDF text often keeps no-break spaces
        Matcher s = SECTION.matcher(resume);
        if (!s.find()) return null;
        String rest = resume.substring(s.end());
        Matcher n = NEXT_SECTION.matcher(rest);
        String section = n.find() ? rest.substring(0, n.start()) : rest;
        Matcher d = DATES.matcher(section);
        if (!d.find()) return null;
        int lineStart = section.lastIndexOf('\n', d.start()) + 1;
        String head = section.substring(lineStart, d.start()).replaceAll("\\s+", " ").strip();
        if (head.isEmpty()) { // the dates on a line of their own: the heading is the line before
            int prev = section.lastIndexOf('\n', Math.max(0, lineStart - 2)) + 1;
            head = section.substring(prev, Math.max(prev, lineStart - 1)).replaceAll("\\s+", " ").strip();
        }
        head = head.replaceAll("\\s*[|–—-]\\s*$", "");
        // "Title, Company – Project" or "Title at Company" or "Title | Company"
        String title = head, company = "";
        Matcher m = Pattern.compile("^(.+?)\\s*(?:,|\\bat\\b|\\||@)\\s*(.+)$").matcher(head);
        if (m.find()) { title = m.group(1).strip(); company = m.group(2).split("\\s+[–—-]\\s+|\\s+\\|\\s+")[0].strip(); }
        boolean current = d.group(5) != null;
        int lineEnd = section.indexOf('\n', d.end());
        String after = lineEnd < 0 ? "" : section.substring(lineEnd + 1);
        Matcher next = DATES.matcher(after); // the next dated entry ends this one's bullets
        if (next.find()) after = after.substring(0, after.lastIndexOf('\n', next.start()) + 1);
        String description = after.lines().map(String::strip).filter(l -> !l.isEmpty() && !l.matches("(?i)^(live|github|link)s?:.*"))
                .map(l -> l.replaceFirst("^[•·*▪-]\\s*", "\u0000")) // a bullet starts a new line; other lines carry the one before on
                .reduce((a, b) -> a + (b.startsWith("\u0000") ? "\n" : " ") + b).orElse("").replace("\u0000", "").strip();
        return new ResumeExperience(title, company, month(d.group(1)), Integer.parseInt(d.group(2)),
                current ? 0 : month(d.group(3)), current ? 0 : Integer.parseInt(d.group(4)), current,
                description.length() > 1900 ? description.substring(0, 1900) : description);
    }

    private static int month(String m) {
        return "janfebmaraprmayjunjulaugsepoctnovdec".indexOf(m.substring(0, 3).toLowerCase(Locale.ROOT)) / 3 + 1;
    }
}
