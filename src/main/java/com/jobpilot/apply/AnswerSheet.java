package com.jobpilot.apply;

import java.util.List;

/**
 * Everything you need to fill one application in your own browser: your details, and each question on the
 * job's form with the answer JobPilot prepared, ready to copy. Stored as JSON on the job.
 *
 * @param details  your basic details (name, email, phone, links, salary…), always available
 * @param form     the questions read from the job's real application form, with answers
 * @param formRead whether the form itself could be read (some sites block automated reading)
 */
public record AnswerSheet(List<Item> details, List<Item> form, boolean formRead) {

    /** How an answer was made, which decides how the panel shows it. */
    public enum Kind {
        /** From your Profile: copy as is. */
        PROFILE,
        /** Written by the local AI from your resume: read it first. */
        AI,
        /** A file to upload. */
        FILE,
        /** An agreement or declaration: read and decide yourself. */
        LEGAL,
        /** Optional personal question (diversity etc.): your choice. */
        OPTIONAL,
        /** JobPilot has no answer: yours to write. */
        YOU
    }

    /** One question and its answer. {@code options} lists the form's choices when it has them. */
    public record Item(String question, String answer, Kind kind, boolean required, List<String> options) {

        public static Item of(String question, String answer, Kind kind, boolean required) {
            return new Item(question, answer, kind, required, List.of());
        }

        /** True when there is text worth a Copy button. */
        public boolean copyable() {
            return answer != null && !answer.isBlank() && (kind == Kind.PROFILE || kind == Kind.AI);
        }
    }

    public long forYou() {
        return form.stream().filter(i -> i.kind() == Kind.YOU || i.kind() == Kind.LEGAL).count();
    }
}
