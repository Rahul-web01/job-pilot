package com.jobpilot.tailor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.SkillVocabulary;

/**
 * Reads the resume PDF back the way an applicant-tracking system does (its text layer, not the picture) and checks
 * what such a system would see: your name, email and phone as real text, no broken characters, a sane length, and
 * how many of the job's keywords appear. Missing keywords are split into ones you can honestly add (they're in your
 * profile or original resume) and real gaps (never added: that would be claiming a skill you don't have).
 */
public final class AtsCheck {

    public record Report(int pages, boolean nameOk, boolean emailOk, boolean phoneOk, boolean garbled,
            List<String> found, List<String> addable, List<String> gaps) {

        public int coverage() {
            int asked = found.size() + addable.size() + gaps.size();
            return asked == 0 ? 100 : Math.round(100f * found.size() / asked);
        }

        public boolean contactOk() {
            return nameOk && emailOk && phoneOk && !garbled;
        }
    }

    private AtsCheck() {
    }

    public static Report check(Path pdf, Profile p, String jobDescription) throws IOException {
        try (var doc = Loader.loadPDF(Files.readAllBytes(pdf))) {
            return check(new PDFTextStripper().getText(doc), doc.getNumberOfPages(), p, jobDescription);
        }
    }

    static Report check(String text, int pages, Profile p, String jobDescription) {
        String flat = text.replaceAll("\\s+", " ");
        String lower = flat.toLowerCase(java.util.Locale.ROOT);
        String name = p.getFullName() == null ? "" : p.getFullName().strip().toLowerCase(java.util.Locale.ROOT);
        boolean nameOk = name.isEmpty() || lower.contains(name);
        boolean emailOk = p.getEmail() == null || p.getEmail().isBlank() || lower.contains(p.getEmail().strip().toLowerCase(java.util.Locale.ROOT));
        String digits = p.getPhone() == null ? "" : p.getPhone().replaceAll("\\D", "");
        String last10 = digits.length() > 10 ? digits.substring(digits.length() - 10) : digits;
        boolean phoneOk = last10.isEmpty() || flat.replaceAll("\\D", "").contains(last10);
        // U+FFFD, private-use icon glyphs or control characters: the parser would read rubbish there
        long bad = text.codePoints().filter(c -> c == 0xFFFD || (c >= 0xE000 && c <= 0xF8FF) || (c < 32 && c != '\n' && c != '\r' && c != '\t')).count();
        boolean garbled = bad > 3;

        String yours = (p.getSkills() == null ? "" : p.getSkills()) + "\n" + (p.getResumeText() == null ? "" : p.getResumeText());
        List<String> found = new ArrayList<>(), addable = new ArrayList<>(), gaps = new ArrayList<>();
        for (SkillVocabulary.Skill sk : SkillVocabulary.in(jobDescription)) {
            if (SkillVocabulary.mentioned(flat, sk)) found.add(sk.name());
            else if (SkillVocabulary.mentioned(yours, sk)) addable.add(sk.name());
            else gaps.add(sk.name());
        }
        return new Report(pages, nameOk, emailOk, phoneOk, garbled, found, addable, gaps);
    }
}
