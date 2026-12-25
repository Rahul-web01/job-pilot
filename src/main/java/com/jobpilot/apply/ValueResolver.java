package com.jobpilot.apply;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BiFunction;
import java.util.regex.Pattern;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

/** Decides the value for a form field from the Profile, the job's documents, the AnswerSheet answers and (optionally) the AI. */
final class ValueResolver {

    private ValueResolver() {
    }

    /**
     * The answer for one question on a form, worked out from your Profile, this job's tailored documents,
     * your own answers and (for required open questions only) the local AI. Nothing is filled in.
     *
     * @param kind "text", "textarea", "select", "radio", "checkbox"…
     */
    static AnswerSheet.Item answerOne(Profile p, Job job, QuestionAnswerer answerer, BiFunction<String, String, String> ai,
            String label, String kind, boolean required, List<String> options) {
        options = options == null ? List.of() : options;
        String basic = basic(p, label);
        if (basic == null && rx("^cover letter").matcher(label.strip()).find() && kind.equals("textarea")) {
            basic = job.getCoverLetter(); // this job's tailored cover letter
        }
        if (basic == null && rx("^(professional )?summary$|^about (you|yourself)$").matcher(label.strip()).find()) {
            basic = job.getTailoredSummary(); // the summary at the top of your tailored resume
        }
        if (basic != null) {
            return new AnswerSheet.Item(label, basic, AnswerSheet.Kind.PROFILE, required, options);
        }
        var a = answerer.answer(label);
        if (a.answered()) {
            String text = a.text();
            if (!options.isEmpty()) {
                List<String> picks = a.many() ? all(options, a) : listOf(best(options, a));
                if (!picks.isEmpty()) {
                    text = String.join(", ", picks);
                }
            }
            return new AnswerSheet.Item(label, text, AnswerSheet.Kind.PROFILE, required, options);
        }
        AnswerSheet.Kind k = switch (a.skip()) {
            case LEGAL -> AnswerSheet.Kind.LEGAL;
            case DEMOGRAPHIC -> AnswerSheet.Kind.OPTIONAL;
            default -> AnswerSheet.Kind.YOU;
        };
        String text = switch (a.skip()) {
            case LEGAL -> "Read it and decide yourself";
            case DEMOGRAPHIC -> "Optional: your choice";
            case NO_ANSWER -> "Not in your Profile yet: add it under Application answers";
            default -> null;
        };
        if (a.skip() == QuestionAnswerer.Skip.UNKNOWN && ai != null && required
                && (kind.equals("text") || kind.equals("textarea")) && openQuestion(label)) {
            String written = ai.apply(label, kind);
            if (written != null && !written.isBlank()) {
                k = AnswerSheet.Kind.AI;
                text = written.strip();
            }
        }
        return new AnswerSheet.Item(label, text, k, required, options);
    }

    /** Name, email and phone boxes, matched by label the same way filling does. */
    static String basic(Profile p, String label) {
        // "Full Name: *" and "* Phone" are the same questions as "Full name" and "Phone"
        String l = label.strip().replaceAll("^[*✱✳✲✴＊⁎∗\\s]+", "").replaceAll("[\\s:*✱✳✲✴＊⁎∗]+$", "");
        if (rx("^first name|given name").matcher(l).find()) {
            return p.getFirstName();
        }
        if (rx("^last name|surname|family name").matcher(l).find()) {
            return p.getLastName();
        }
        if (rx("^((full|your|candidate|applicant)('?s)? )?name$|^name of (the )?(candidate|applicant)$").matcher(l).find()) {
            return p.getFullName();
        }
        if (rx("e-?mail").matcher(l).find() && !rx("\\?").matcher(l).find()) {
            return p.getEmail();
        }
        if (rx("^(phone|mobile)( number)?|^(mobile|phone) (phone|no)").matcher(l).find()) {
            return p.getPhone();
        }
        return null;
    }

    /** Questions that ask for a written answer ("Why…", "Describe…"), not a fact like a rating or a yes/no. */
    static boolean openQuestion(String label) {
        String l = QuestionAnswerer.norm(label);
        if (l.matches("^(are|do|does|did|will|would|can|could|have|has|is) you\\b.*") || l.matches(".*\\b(link|url)\\b.*")) {
            return false;
        }
        return l.matches(".*\\b(why|describe|tell us|explain|share|what (excites|interests|motivates|attracts|makes)|"
                + "how (would|do|did|have) you|about yourself|about you|past internship|previous internship|"
                + "a project|your experience with|additional information|anything else|cover letter|motivation).*");
    }

    /** The first option matching the answer's patterns, in the patterns' order. */
    static String best(List<String> options, QuestionAnswerer.Answer a) {
        for (Pattern pt : a.prefer()) {
            for (String o : options) {
                if (pt.matcher(o.strip()).find()) {
                    return o;
                }
            }
        }
        return null;
    }

    static List<String> all(List<String> options, QuestionAnswerer.Answer a) {
        List<String> out = new ArrayList<>();
        for (String o : options) {
            if (a.prefer().stream().anyMatch(pt -> pt.matcher(o.strip()).find())) {
                out.add(o);
            }
        }
        return out;
    }

    /** What to type into a searchable dropdown: the first words are enough and survive small spelling differences. */
    static String searchText(String text) {
        String[] words = text.strip().split("\\s+");
        return words.length <= 2 ? text.strip() : words[0] + " " + words[1];
    }

    static List<String> listOf(String s) {
        return s == null ? List.of() : List.of(s);
    }

    static Pattern rx(String s) {
        return Pattern.compile(s, Pattern.CASE_INSENSITIVE);
    }
}
