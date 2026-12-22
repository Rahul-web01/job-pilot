package com.jobpilot.inbox;

import java.util.Locale;
import java.util.regex.Pattern;

/** Reads a reply's subject and text and says what it means. Plain rules: instant, and no AI guessing. */
public final class ReplyClassifier {

    private static final Pattern BOUNCE = p("delivery status notification|undeliver|mail delivery (failed|subsystem)|address not found|delivery has failed|returned mail|failure notice|message not delivered");
    private static final Pattern AUTO = p("out of (the )?office|auto(matic)?[- ]?reply|autoreply|on (annual )?leave|away from (my|the) (desk|office)"
            + "|do not reply|this (mailbox|inbox) is not monitored|delivery status notification|undeliver|mail delivery (failed|subsystem)|address not found");
    private static final Pattern REJECT = p("unfortunately|regret to inform|not (be )?mov(e|ing) forward|decided (not )?to (move|proceed|pursue) (forward )?with other"
            + "|other candidates|not (been )?selected|no longer (being )?considered|position has been filled|will not be proceeding|not a (good )?fit|unable to offer"
            + "|we won't be|we will not be moving|keep your (resume|profile|cv) on file|not shortlisted");
    private static final Pattern OFFER = p("offer letter|pleased to offer|happy to offer|extend (you )?an offer|job offer|offer of employment|compensation package");
    private static final Pattern INTERVIEW = p("interview|schedule a (call|chat|meeting)|availability|available for a (call|chat)|calendly|meet\\.google|zoom\\.us|teams\\.microsoft"
            + "|book a (slot|time)|time slot|phone screen|screening call|speak with you|discussion round|hr round|technical round");
    private static final Pattern ASSESS = p("assessment|assignment|coding (test|challenge|round)|online test|hackerrank|codility|hackerearth|mettl|take[- ]home|aptitude test|test link");
    private static final Pattern INFO = p("could you (please )?(share|send|provide)|please (share|send|provide|confirm)|kindly (share|send|provide|confirm)|expected (ctc|salary)"
            + "|current ctc|notice period|updated (resume|cv)|your availability|let us know");
    private static final Pattern TICKET = p("ticket (received|#|no)|\\[request received\\]|request #?\\d+ (received|created)|we.ve received your (request|email)");
    private static final Pattern RECEIVED = p("thank(s| you) for (applying|your application|your interest)|we (have )?received your application|application (has been )?received"
            + "|successfully (submitted|applied)|we('ll| will) review your application");

    /** "We couldn't deliver your recent email", "the recipient address doesn't exist": a bounce, whatever the subject. */
    private static final Pattern BOUNCE_BODY = p("couldn.t deliver your (recent )?(email|message)|recipient address (doesn.t|does not) exist|address (couldn.t|could not) be found");
    /** Mail that needs no answer: ratings, ticket updates without a person's words, confirmations from job sites. */
    private static final Pattern NO_ANSWER = p("rate your conversation|how would you rate|give (us )?(a )?rating|your application has been submitted|application (was )?successfully submitted"
            + "|if there.s a match, we will");
    /** "Please submit your profile via forge.example.com", "we do not accept applications through this mailbox". */
    private static final Pattern APPLY_ON_SITE = p("(submit|send) your (profile|application|resume|cv) (directly )?(via|through|on|at)|apply (directly )?(via|through|on|at) (our|the)"
            + "|do not accept applications (through|via|by) (this|email)|(visit|use) our careers? (page|site|portal)|please apply (online|on our)");
    /** A support desk or another team: "not the appropriate channel", "this inbox handles support for customers". */
    private static final Pattern WRONG_CONTACT = p("not the (appropriate|right|correct) (channel|place|inbox|team)|isn.t the right place|handles support for|dedicated to (product )?support"
            + "|reach out (directly )?to (our|the) hr|wrong (team|department|address)");

    private ReplyClassifier() {
    }

    private static Pattern p(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    public static ReplyKind classify(String subject, String body) {
        String s = (subject == null ? "" : subject) + "\n" + firstPart(body);
        String low = s.toLowerCase(Locale.ROOT).replaceAll("\\s+", " "); // wrapped lines read as one sentence
        if (BOUNCE.matcher(subject == null ? "" : subject.toLowerCase(Locale.ROOT)).find()) return ReplyKind.BOUNCED;
        if (BOUNCE_BODY.matcher(low).find()) return ReplyKind.BOUNCED;
        if (AUTO.matcher(low).find() || TICKET.matcher(subject == null ? "" : subject).find() || NO_ANSWER.matcher(low).find()) return ReplyKind.AUTO_REPLY;
        if (APPLY_ON_SITE.matcher(low).find()) return ReplyKind.APPLY_ON_SITE;
        if (OFFER.matcher(low).find() && !REJECT.matcher(low).find()) return ReplyKind.OFFER;
        if (REJECT.matcher(low).find()) return ReplyKind.REJECTED;
        if (ASSESS.matcher(low).find()) return ReplyKind.ASSESSMENT;
        if (INTERVIEW.matcher(low).find()) return ReplyKind.INTERVIEW;
        if (INFO.matcher(low).find() || ReplyWriter.RESEND_ONE_FILE.matcher(low).find()) return ReplyKind.NEEDS_INFO;
        if (WRONG_CONTACT.matcher(low).find()) return ReplyKind.WRONG_CONTACT;
        if (ReplyWriter.questions(firstPart(body)).size() > 0) return ReplyKind.NEEDS_INFO; // a question to answer
        if (RECEIVED.matcher(low).find()) return ReplyKind.RECEIVED;
        return ReplyKind.OTHER;
    }

    /** The new text only: quoted earlier messages ("On Mon, ... wrote:", "> ...") are left out. */
    static String firstPart(String body) {
        if (body == null) return "";
        StringBuilder out = new StringBuilder();
        for (String line : body.split("\\R")) {
            String l = line.strip();
            if (l.matches("(?i)^on .{5,120} wrote:$") || l.startsWith("-----Original Message") || l.matches("(?i)^from: .+@.+")) break;
            if (!l.startsWith(">")) out.append(l).append('\n');
        }
        return out.length() > 6000 ? out.substring(0, 6000) : out.toString();
    }
}
