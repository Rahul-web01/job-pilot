package com.jobpilot.inbox;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

/**
 * Writes the reply to an email you received from what that email actually says: each question gets an answer from
 * your Profile, interview times they offered are confirmed, a test's platform and deadline are named, an "apply on
 * our site" gets the link back. Plain rules, instant, no AI. Anything it can't answer is left as a [Please answer: …]
 * line for you to fill in before sending.
 */
public final class ReplyWriter {

    static final Pattern RESEND_ONE_FILE = p("multiple files attached|only a single file|send(ing)? only (one|a single) (file|attachment)");
    private static final Pattern URL = p("https?://[^\\s<>\"')\\]]+|\\b(?:[a-z0-9-]+\\.)+(?:com|io|ai|in|co|org|jobs|net|app)(?:/[^\\s<>\"')\\]]*)?");
    private static final Pattern SCHEDULER = p("calendly\\.com|cal\\.com|zcal\\.co|calendar\\.app\\.google|hubspot\\.com/meetings");
    private static final Pattern MEETING = p("meet\\.google|zoom\\.us|teams\\.microsoft|teams\\.live|webex");
    private static final Pattern DAY = p("\\b(mon|tues|wednes|thurs|fri|satur|sun)day\\b|\\b(today|tomorrow)\\b"
            + "|\\b\\d{1,2}(st|nd|rd|th)?\\s+(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\b"
            + "|\\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\\s+\\d{1,2}(st|nd|rd|th)?\\b|\\b\\d{1,2}/\\d{1,2}(/\\d{2,4})?\\b");
    private static final Pattern TIME = p("\\b\\d{1,2}(:\\d{2})?\\s*(am|pm)\\b|\\b\\d{1,2}:\\d{2}\\b");
    private static final Pattern DEADLINE = p("within \\d+\\s*(hours?|hrs?|days?)|by (end of (the )?day|eod|tomorrow|(mon|tues|wednes|thurs|fri|satur|sun)day[^.,\\n]{0,25}"
            + "|\\d{1,2}(st|nd|rd|th)?\\s+[a-z]{3,9}[^.,\\n]{0,15}|[a-z]{3,9}\\s+\\d{1,2}(st|nd|rd|th)?[^.,\\n]{0,15})");
    private static final Pattern PLATFORM = p("hackerrank|codility|hackerearth|mettl|codesignal|testgorilla|imocha|coderbyte|google form");
    private static final Pattern REQUEST = p("^(please|kindly|could you|can you|would you|request you to)\\b.*\\b(share|send|provide|confirm|tell|let (us|me) know|fill|update)\\b");
    private static final Pattern BOILERPLATE = p("let (us|me) know if you have any (other )?questions|feel free to|don.t hesitate|any questions\\?$|how are you");

    private ReplyWriter() {
    }

    private static Pattern p(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE);
    }

    /** The questions and requests in an email's own text (not the quoted earlier messages). */
    static List<String> questions(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        String plain = text.replaceAll("<[^>]+>", " ").replaceAll("https?://\\S+", "LINK")
                .replaceAll("(?<=[a-z,])[ \\t]*\\R[ \\t]*(?=[a-z])", " "); // a sentence wrapped over two lines
        for (String s : plain.split("(?<=[.?!])\\s+|\\R")) {
            String q = s.strip();
            if (q.length() < 8 || q.length() > 300 || BOILERPLATE.matcher(q).find()) continue;
            if (q.endsWith("?") || REQUEST.matcher(q).find()) out.add(q);
        }
        return out;
    }

    /** The reply to send, or null when the email needs none. */
    public static String write(ReplyKind kind, InboxReply r, Job job, Profile p) {
        return write(kind, r, job, p, null);
    }

    /** {@code yours}: the email you sent them, so your own sentences they quoted back aren't taken for their questions. */
    public static String write(ReplyKind kind, InboxReply r, Job job, Profile p, String yours) {
        String text = ReplyClassifier.firstPart(r.getBody()).replaceAll("<[^>]+>", " ");
        String role = job.getTitle() == null ? "the role" : "the " + job.getTitle().strip() + " role";
        List<String> asked = questions(text);
        String mine = yours == null ? "" : yours.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
        asked.removeIf(q -> !mine.isEmpty() && mine.contains(q.replaceAll("\\s+", " ").toLowerCase(Locale.ROOT)));
        StringBuilder b = new StringBuilder();
        switch (kind) {
            case INTERVIEW -> {
                b.append("Thank you for the invitation to interview for ").append(role).append(".\n\n");
                String scheduler = firstUrl(text, SCHEDULER);
                List<String> slots = slots(text);
                if (scheduler != null) {
                    b.append("I'll book a slot through your scheduling link (").append(scheduler).append(") and confirm here once it's done.");
                } else if (!slots.isEmpty()) {
                    b.append("The time you suggested works for me: ").append(slots.get(0)).append(". I'll be there");
                    b.append(firstUrl(text, MEETING) != null ? " and will join using the link you shared." : ".");
                    if (slots.size() > 1) b.append(" If that one is taken, the other times you mentioned work for me too.");
                } else {
                    b.append("I'm available any weekday this week between 10 AM and 6 PM IST. Please share a time that suits you, "
                            + "or send a calendar invite, and I'll confirm right away.");
                }
                asked.removeIf(q -> DAY.matcher(q).find() || TIME.matcher(q).find() || q.toLowerCase(Locale.ROOT).contains("availab"));
            }
            case ASSESSMENT -> {
                String platform = find(text, PLATFORM);
                String deadline = find(text, DEADLINE);
                b.append("Thank you for moving me to the next step for ").append(role).append(". I'll complete the ")
                        .append(platform == null ? "" : cap(platform) + " ").append("assessment ")
                        .append(deadline == null ? "within the given time" : deadline.strip())
                        .append(" and let you know as soon as it's submitted.");
                asked.removeIf(q -> PLATFORM.matcher(q).find() || q.toLowerCase(Locale.ROOT).matches(".*(complete|attempt|test|assessment|link).*"));
            }
            case APPLY_ON_SITE -> {
                String url = firstUrl(text, null);
                b.append("Thank you for pointing me to the right place. I'll submit my application for ").append(role)
                        .append(" through ").append(url == null ? "your careers site" : url).append(" today.");
                asked.clear();
            }
            case WRONG_CONTACT -> b.append("Thank you for letting me know, and sorry for writing to the wrong inbox. Could you please share "
                    + "the email address of your HR or recruitment team, or forward my application to them? My resume and cover letter "
                    + "are attached to my earlier email.");
            case NEEDS_INFO -> {
                if (RESEND_ONE_FILE.matcher(text).find()) {
                    b.append("Sorry about that. I've attached my resume as a single PDF this time.");
                    if (!blank(job.getCoverLetter())) b.append("\n\nMy cover letter, as text:\n\n").append(job.getCoverLetter().strip());
                    asked.clear();
                } else {
                    b.append("Thank you for your reply about ").append(role).append(".");
                }
                if (text.toLowerCase(Locale.ROOT).matches("(?s).*direct you to (our|the) (team|recruit).*")) {
                    asked.add("__forward");
                }
            }
            case OFFER -> b.append("Thank you so much for the offer for ").append(role).append(". I'm very happy to hear this.\n\n"
                    + "Could you please share the offer letter and the next steps? I'll go through it and get back to you shortly.");
            case REJECTED -> b.append("Thank you for letting me know, and for considering me for ").append(role).append(". "
                    + "I'd be grateful if you could keep me in mind for future openings that fit my profile.");
            case OTHER -> b.append("Thank you for your reply about ").append(role).append(". I'm still very interested and happy to share "
                    + "anything that helps, or to talk whenever suits you.");
            case RECEIVED, AUTO_REPLY, BOUNCED -> {
                return null;
            }
        }
        if (!asked.isEmpty() && kind != ReplyKind.REJECTED) {
            List<String> answers = new ArrayList<>();
            for (String q : asked) {
                String a = answer(q, job, p);
                String line = a != null ? a : "[Please answer: " + q + "]";
                if (!answers.contains(line)) answers.add(line);
            }
            b.append("\n\n");
            if (answers.size() == 1) b.append(answers.get(0));
            else answers.forEach(a -> b.append("- ").append(a).append('\n'));
        }
        String body = b.toString().strip();
        return "Hi " + firstName(r.getFromName(), job.getCompany()) + ",\n\n" + body + "\n\nBest regards,\n" + p.getFullName()
                + (blank(p.getPhone()) ? "" : "\n" + p.getPhone()) + (blank(p.getLinkedinUrl()) ? "" : "\n" + p.getLinkedinUrl());
    }

    /** An answer from your Profile to one question, or null when it isn't something the Profile knows. */
    static String answer(String question, Job job, Profile p) {
        if (question.equals("__forward")) return "I'd be grateful if you could pass my application on to that team.";
        String q = question.toLowerCase(Locale.ROOT);
        String title = job.getTitle() == null ? "the role" : job.getTitle().strip();
        String grad = (blank(p.getGradMonth()) ? "" : p.getGradMonth() + " ") + (blank(p.getGradYear()) ? "" : p.getGradYear());
        if (q.matches(".*(based in|location|which (city|office|country)|relocat|on-?site|work from (the )?office|hybrid|remote).*")) {
            String loc = blank(job.getLocation()) ? null : job.getLocation().strip();
            String s = loc == null ? "I applied for the " + title + " role." : "Yes, I applied for the " + title + " role based in " + loc + ".";
            if (q.matches(".*(relocat|on-?site|office|hybrid).*") && !"no".equalsIgnoreCase(String.valueOf(p.getOnsiteOk()).strip())) {
                s += " I'm happy to relocate and work from the office.";
            }
            return s;
        }
        if (q.matches(".*(current (ctc|salary|compensation|package)).*")) {
            String expected = q.contains("expected") && !blank(p.getExpectedSalary())
                    ? " My expected CTC is " + p.getExpectedSalary().strip() + ", and I'm open to discussion." : "";
            return "As a fresher I don't have a current CTC." + expected;
        }
        if (q.matches(".*(expected (ctc|salary|compensation|package)|salary expectation|ctc|salary).*")) {
            return blank(p.getExpectedSalary()) ? null : "My expected CTC is " + p.getExpectedSalary().strip() + ", and I'm open to discussion.";
        }
        if (q.matches(".*(notice period|when can you (join|start)|joining|start date|earliest|available to (join|start)).*")) {
            if (!blank(p.getNoticePeriod())) return "Notice period / joining: " + p.getNoticePeriod().strip() + ".";
            return "I can start an internship right away" + (grad.isBlank() ? "" : " and join full time after graduating in " + grad) + ".";
        }
        if (q.matches(".*(experience|years of|fresher).*")) {
            return "I'm a fresher: " + join(p.getDegree(), p.getDiscipline()) + (grad.isBlank() ? "" : " (graduating " + grad + ")")
                    + (blank(p.getCurrentTitle()) ? "" : ", currently " + p.getCurrentTitle().strip()) + ".";
        }
        if (q.matches(".*(cgpa|gpa|percentage|grades|marks|score).*")) {
            return blank(p.getCgpa()) ? null : "My CGPA is " + p.getCgpa().strip() + ".";
        }
        if (q.matches(".*(graduat|passing year|batch|year of passing).*")) {
            return grad.isBlank() ? null : "I graduate in " + grad + ".";
        }
        if (q.matches(".*(college|university|degree|qualification|education).*")) {
            return join(p.getDegree(), p.getDiscipline()) + (blank(p.getSchool()) ? "" : ", " + p.getSchool().strip()) + ".";
        }
        if (q.matches(".*(resume|cv)\\b.*")) return "I've attached my resume.";
        if (q.contains("linkedin")) return blank(p.getLinkedinUrl()) ? null : "LinkedIn: " + p.getLinkedinUrl().strip();
        if (q.matches(".*(github|portfolio|projects?|work samples?).*")) {
            String links = join(blank(p.getGithubUrl()) ? null : "GitHub: " + p.getGithubUrl().strip(),
                    blank(p.getPortfolioUrl()) ? null : "Portfolio: " + p.getPortfolioUrl().strip());
            return links.isBlank() ? null : links;
        }
        if (q.matches(".*(phone|contact number|mobile|reach you|call you).*")) {
            return blank(p.getPhone()) ? null : "You can reach me on " + p.getPhone().strip() + ".";
        }
        if (q.matches(".*(date of birth|\\bdob\\b|your age).*")) {
            return blank(p.getDateOfBirth()) ? null : "Date of birth: " + p.getDateOfBirth().strip() + ".";
        }
        if (q.matches(".*(nationality|citizen|work authori[sz]ation|authori[sz]ed to work|visa|sponsor).*")) {
            String s = join(blank(p.getNationality()) ? null : "I'm " + p.getNationality().strip(),
                    blank(p.getWorkAuthorization()) ? null : p.getWorkAuthorization().strip());
            return s.isBlank() ? null : s + ", and I don't need visa sponsorship to work in India.";
        }
        if (q.matches(".*(still interested|are you interested|interested in).*")) return "Yes, I'm still very interested in the role.";
        return null;
    }

    /** Sentences that offer a day or time ("Tuesday 23rd Dec at 11 AM IST"), as written. */
    private static List<String> slots(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.split("(?<=[.!?])\\s+|\\R")) {
            String t = s.strip().replaceAll("^[-*•\\d.)\\s]+", "");
            if (t.length() > 3 && t.length() < 160 && (DAY.matcher(t).find() || TIME.matcher(t).find()) && !t.contains("wrote:")) {
                out.add(t.replaceAll("[.]$", ""));
            }
        }
        return out;
    }

    private static String firstUrl(String text, Pattern kind) {
        Matcher m = URL.matcher(text);
        while (m.find()) {
            String u = m.group().replaceAll("[.,;:]+$", "");
            if (u.contains("@") || u.matches("(?i).*(linkedin\\.com|unsubscribe|zendesk|helpcenter|aka\\.ms).*")) continue;
            if (kind == null || kind.matcher(u).find()) return u;
        }
        return null;
    }

    private static String find(String text, Pattern p) {
        Matcher m = p.matcher(text);
        return m.find() ? m.group() : null;
    }

    private static String cap(String s) {
        return s.equalsIgnoreCase("hackerrank") ? "HackerRank" : s.equalsIgnoreCase("hackerearth") ? "HackerEarth"
                : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private static String join(String a, String b) {
        return String.join(", ", java.util.stream.Stream.of(a, b).filter(x -> !blank(x)).map(String::strip).toList());
    }

    static String firstName(String fromName, String company) {
        if (fromName != null && !fromName.isBlank()
                && !fromName.toLowerCase(Locale.ROOT).matches(".*(team|careers|hr|recruit|talent|hiring|noreply|no-reply|jobs|support|people|technology).*")) {
            return fromName.strip().split("\\s+")[0].replaceAll("[^\\p{L}]", "");
        }
        return company == null || company.isBlank() ? "there" : company.strip() + " team";
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
