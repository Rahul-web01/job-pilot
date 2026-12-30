package com.jobpilot.inbox;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.outreach.MailService;
import com.jobpilot.outreach.OutreachEmail;
import com.jobpilot.outreach.OutreachEmailRepository;
import com.jobpilot.outreach.OutreachStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.tailor.PdfService;

import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;

/**
 * Reads your Gmail inbox (read-only, with the same App Password used for sending) for replies from companies you
 * applied to or emailed. Each reply is sorted (interview, test, rejection, offer…), the job's status is updated,
 * and a reply is drafted. Nothing is sent until you press Send. Other emails are never stored.
 */
@Service
public class InboxService {

    private static final Logger log = LoggerFactory.getLogger(InboxService.class);
    static final Duration LOOK_BACK = Duration.ofDays(30);
    private static final int MAX_MESSAGES = 600;

    private static final Set<String> FREE_MAIL = Set.of("gmail.com", "googlemail.com", "yahoo.com", "yahoo.in", "outlook.com",
            "hotmail.com", "live.com", "icloud.com", "rediffmail.com", "proton.me", "protonmail.com", "aol.com");
    /** Hiring tools that send emails for many companies: the company name in the subject says which job. */
    private static final Pattern HIRING_TOOLS = Pattern.compile("greenhouse|lever\\.co|myworkday|workday|smartrecruiters|ashbyhq|workable|zohorecruit"
            + "|keka|darwinbox|freshteam|recruitee|breezy|icims|jobvite|taleo|successfactors|naukri|instahyre|wellfound|cutshort|hirist|turing|manatal|careers-page");
    private static final Pattern ABOUT_A_JOB = Pattern.compile("applica|applied|applying|candida|position|interview|role|opening|hiring|assessment|offer|resume|cv",
            Pattern.CASE_INSENSITIVE);

    private final InboxReplyRepository replies;
    private final JobRepository jobs;
    private final OutreachEmailRepository outreach;
    private final ProfileService profiles;
    private final MailService mail;
    private final PdfService pdfs;
    @org.springframework.beans.factory.annotation.Autowired
    private com.jobpilot.outreach.ContactRepository contacts;
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile String lastResult = "Not checked yet.";
    private volatile Instant lastCheck;

    public InboxService(InboxReplyRepository replies, JobRepository jobs, OutreachEmailRepository outreach, ProfileService profiles,
            MailService mail, PdfService pdfs) {
        this.replies = replies;
        this.jobs = jobs;
        this.outreach = outreach;
        this.profiles = profiles;
        this.mail = mail;
        this.pdfs = pdfs;
    }

    public String lastResult() {
        return lastResult;
    }

    public Instant lastCheck() {
        return lastCheck;
    }

    @Scheduled(initialDelay = 180_000, fixedDelay = 600_000)
    public void scheduled() {
        if (profiles.get().canSendEmail()) {
            check();
        }
    }

    /** Reads new emails now. Returns a line for the page. */
    public String check() {
        if (!busy.compareAndSet(false, true)) {
            return "Already reading your inbox.";
        }
        try {
            lastResult = read();
        } catch (Exception e) {
            log.warn("Reading the inbox failed", e);
            String m = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            lastResult = m.contains("authenticat") || m.contains("invalid credentials")
                    ? "Gmail refused the login. Check the Gmail address and App Password on the Profile tab."
                    : "Couldn't read your inbox: " + e.getMessage();
        } finally {
            lastCheck = Instant.now();
            busy.set(false);
        }
        return lastResult;
    }

    private record Match(Job job, OutreachEmail email, String how) {
    }

    private String read() throws Exception {
        Profile p = profiles.get();
        if (!p.canSendEmail()) {
            return "Add your Gmail address and App Password on the Profile tab first.";
        }
        // what JobPilot knows: emails you sent, and the companies of jobs you applied to
        Map<String, OutreachEmail> byMessageId = new HashMap<>();
        Map<String, OutreachEmail> byAddress = new HashMap<>();
        Map<String, Job> byDomain = new HashMap<>();
        for (OutreachEmail e : outreach.findAllByOrderByIdDesc()) {
            if (e.getStatus() != OutreachStatus.SENT && e.getStatus() != OutreachStatus.REPLIED) continue;
            if (e.getMessageId() != null) byMessageId.put(e.getMessageId().strip(), e);
            byAddress.putIfAbsent(e.getToEmail().toLowerCase(Locale.ROOT), e);
            String d = domain(e.getToEmail());
            if (d != null && !FREE_MAIL.contains(d)) jobs.findById(e.getJobId()).ifPresent(j -> byDomain.putIfAbsent(d, j));
        }
        List<Job> applied = jobs.findByStatusInOrderByStatusChangedAtDesc(
                List.of(JobStatus.APPLIED, JobStatus.EMAILED, JobStatus.INTERVIEW, JobStatus.OFFER, JobStatus.REJECTED));
        Map<String, Job> byName = new HashMap<>();
        for (Job j : applied) {
            if (j.getCompanyDomain() != null) byDomain.putIfAbsent(j.getCompanyDomain().toLowerCase(Locale.ROOT), j);
            String n = name(j.getCompany());
            if (n.length() >= 4) byName.putIfAbsent(n, j);
        }

        Properties props = new Properties();
        props.put("mail.imaps.connectiontimeout", "15000");
        props.put("mail.imaps.timeout", "30000");
        Store store = Session.getInstance(props).getStore("imaps");
        store.connect("imap.gmail.com", 993, p.getSmtpEmail(), p.getSmtpPassword());
        int seen = 0, saved = 0;
        try {
            Folder inbox = store.getFolder("INBOX");
            inbox.open(Folder.READ_ONLY); // never marks anything read
            Message[] msgs = inbox.search(new ReceivedDateTerm(ComparisonTerm.GE, Date.from(Instant.now().minus(LOOK_BACK))));
            FetchProfile fp = new FetchProfile();
            fp.add(FetchProfile.Item.ENVELOPE);
            fp.add(UIDFolder.FetchProfileItem.UID);
            fp.add("In-Reply-To");
            fp.add("References");
            inbox.fetch(msgs, fp);
            String me = p.getSmtpEmail().toLowerCase(Locale.ROOT);
            int unreadable = 0;
            for (int i = msgs.length - 1; i >= 0 && seen < MAX_MESSAGES; i--, seen++) {
                MimeMessage m = (MimeMessage) msgs[i];
                String id;
                try {
                    id = m.getMessageID();
                } catch (jakarta.mail.MessagingException e) {
                    // Gmail sometimes can't hand over one message's header: skip that one, read the rest
                    unreadable++;
                    log.debug("Skipping an email whose header Gmail couldn't send: {}", e.getMessage());
                    continue;
                }
                if (id == null || replies.existsByMessageId(id)) continue;
                if (m.getFrom() == null || m.getFrom().length == 0 || !(m.getFrom()[0] instanceof InternetAddress from)) continue;
                String fromEmail = from.getAddress() == null ? "" : from.getAddress().toLowerCase(Locale.ROOT);
                if (fromEmail.equals(me)) continue;
                Match match = match(m, fromEmail, from.getPersonal(), byMessageId, byAddress, byDomain, byName);
                if (match == null) continue; // not about a job of yours: never stored
                saved += save(m, id, fromEmail, from.getPersonal(), match, p) ? 1 : 0;
            }
            if (unreadable > 0) log.info("Inbox: skipped {} emails Gmail couldn't send the header of", unreadable);
            inbox.close(false);
        } finally {
            store.close();
        }
        return "Read " + seen + " emails from the last " + LOOK_BACK.toDays() + " days: " + saved + " new "
                + (saved == 1 ? "reply" : "replies") + " about your jobs.";
    }

    private Match match(MimeMessage m, String fromEmail, String fromName, Map<String, OutreachEmail> byMessageId,
            Map<String, OutreachEmail> byAddress, Map<String, Job> byDomain, Map<String, Job> byName) throws Exception {
        // 1. a reply in the thread of an email you sent
        for (String h : List.of("In-Reply-To", "References")) {
            String[] v = m.getHeader(h);
            if (v == null) continue;
            for (String ref : String.join(" ", v).split("\\s+")) {
                OutreachEmail e = byMessageId.get(ref.strip());
                if (e != null) return new Match(jobs.findById(e.getJobId()).orElse(null), e, "reply to your email");
            }
        }
        // 2. from the address you wrote to
        OutreachEmail e = byAddress.get(fromEmail);
        if (e != null) return new Match(jobs.findById(e.getJobId()).orElse(null), e, "from the address you emailed");
        String subject = m.getSubject() == null ? "" : m.getSubject();
        // 3. from the company's own domain
        String d = domain(fromEmail);
        if (d != null && !FREE_MAIL.contains(d)) {
            for (var entry : byDomain.entrySet()) {
                if ((d.equals(entry.getKey()) || d.endsWith("." + entry.getKey())) && ABOUT_A_JOB.matcher(subject).find()) {
                    return new Match(entry.getValue(), null, "from " + entry.getKey());
                }
            }
        }
        // 4. a hiring tool (Greenhouse, Workday…) naming the company in the subject or sender name
        if (d != null && HIRING_TOOLS.matcher(d).find() || ABOUT_A_JOB.matcher(subject).find()) {
            String where = name(subject + " " + (fromName == null ? "" : fromName));
            for (var entry : byName.entrySet()) {
                if (Pattern.compile("(^|\\s)" + Pattern.quote(entry.getKey()) + "(\\s|$)").matcher(where).find()
                        && ABOUT_A_JOB.matcher(subject).find()) {
                    return new Match(entry.getValue(), null, "names " + entry.getValue().getCompany());
                }
            }
        }
        return null;
    }

    private boolean save(MimeMessage m, String id, String fromEmail, String fromName, Match match, Profile p) {
        try {
            InboxReply r = new InboxReply();
            r.setMessageId(id);
            r.setFromEmail(fromEmail);
            r.setFromName(fromName);
            r.setSubject(cut(m.getSubject(), 490));
            r.setBody(cut(text(m), 20_000));
            Date when = m.getReceivedDate() != null ? m.getReceivedDate() : m.getSentDate();
            r.setReceivedAt(when == null ? Instant.now() : when.toInstant());
            r.setMatchedBy(match.how());
            r.setJobId(match.job() == null ? null : match.job().getId());
            r.setOutreachEmailId(match.email() == null ? null : match.email().getId());
            ReplyKind kind = ReplyClassifier.classify(r.getSubject(), r.getBody());
            r.setKind(kind);
            r.setDraft(match.job() == null ? null : draft(kind, r, match.job(), p));
            r.setState(r.getDraft() == null ? InboxReply.State.DONE : InboxReply.State.NEW);
            replies.save(r);
            track(kind, match);
            return true;
        } catch (Exception e) {
            log.warn("Couldn't save email {}: {}", id, e.getMessage());
            return false;
        }
    }

    /** Moves the job along: interview / test → Interview, offer → Offer, rejection → Rejected. */
    private void track(ReplyKind kind, Match match) {
        if (kind == ReplyKind.BOUNCED && match.email() != null) {
            // the address doesn't exist: mark the email failed and drop that contact so it's never used again
            match.email().setStatus(OutreachStatus.FAILED);
            match.email().setError("Bounced: the address doesn't exist.");
            outreach.save(match.email());
            if (match.email().getContactId() != null) contacts.deleteById(match.email().getContactId());
            // every other draft to that address, and the address for any other job, goes too
            String to = match.email().getToEmail();
            if (to != null) {
                outreach.deleteAll(outreach.findByToEmailIgnoreCaseAndStatusIn(to,
                        java.util.List.of(OutreachStatus.DRAFT, OutreachStatus.DRAFTING)));
                contacts.deleteAll(contacts.findByEmailIgnoreCase(to));
            }
            return;
        }
        if (match.email() != null && match.email().getStatus() == OutreachStatus.SENT && kind != ReplyKind.AUTO_REPLY) {
            match.email().setStatus(OutreachStatus.REPLIED);
            outreach.save(match.email());
        }
        Job j = match.job();
        if (j == null) return;
        JobStatus to = switch (kind) {
            case INTERVIEW, ASSESSMENT -> j.getStatus().ordinal() < JobStatus.INTERVIEW.ordinal() ? JobStatus.INTERVIEW : null;
            case OFFER -> JobStatus.OFFER;
            case REJECTED -> j.getStatus() == JobStatus.OFFER ? null : JobStatus.REJECTED;
            default -> null;
        };
        if (to != null && to != j.getStatus()) {
            j.setStatus(to);
            j.setStatusChangedAt(Instant.now());
            jobs.save(j);
        }
    }

    /** A short reply for you to check. Null when none is needed (auto-replies, "we received your application"). */
    String draft(ReplyKind kind, InboxReply r, Job job, Profile p) {
        // everything you emailed this company, so your own words they quoted back aren't read as their questions
        String yours = String.join("\n", outreach.findByJobIdOrderByIdAsc(job.getId()).stream()
                .map(e -> e.getBody() == null ? "" : e.getBody()).toList());
        return ReplyWriter.write(kind, r, job, p, yours);
    }


    /** Sends the reply you checked, in the same email thread. */
    public void send(long id, String text) {
        InboxReply r = replies.findById(id).orElseThrow();
        if (r.getState() == InboxReply.State.SENT) throw new IllegalStateException("This reply was already sent.");
        Profile p = profiles.get();
        String body = text == null || text.isBlank() ? r.getDraft() : text.replace("\r", "").strip();
        if (body == null || body.isBlank()) throw new IllegalStateException("Write a reply first.");
        Job job = r.getJobId() == null ? null : jobs.findById(r.getJobId()).orElse(null);
        List<MailService.Attachment> files = new ArrayList<>();
        if (job != null && r.getKind() == ReplyKind.NEEDS_INFO) {
            Path cv = pdfs.file(job, PdfService.RESUME);
            if (cv == null) cv = profiles.originalResumePdf();
            if (cv != null) files.add(new MailService.Attachment(cv, PdfService.niceName(p, job, "Resume")));
        }
        String subject = r.getSubject() == null ? "Re:" : r.getSubject().regionMatches(true, 0, "re:", 0, 3) ? r.getSubject() : "Re: " + r.getSubject();
        try {
            mail.send(p, r.getFromEmail(), r.getFromName(), subject, body, files, r.getMessageId());
            r.setDraft(body);
            r.setState(InboxReply.State.SENT);
            r.setSentAt(Instant.now());
            r.setError(null);
        } catch (Exception e) {
            r.setError("Not sent: " + e.getMessage());
            replies.save(r);
            throw new IllegalStateException(r.getError());
        }
        replies.save(r);
    }

    public void saveDraft(long id, String text) {
        InboxReply r = replies.findById(id).orElseThrow();
        if (r.getState() != InboxReply.State.SENT) {
            r.setDraft(text == null ? null : text.replace("\r", "").strip());
            replies.save(r);
        }
    }

    public void done(long id) {
        InboxReply r = replies.findById(id).orElseThrow();
        if (r.getState() != InboxReply.State.SENT) {
            r.setState(InboxReply.State.DONE);
            replies.save(r);
        }
    }

    /** You corrected what the email means: the job's status follows. */
    public void setKind(long id, ReplyKind kind) {
        InboxReply r = replies.findById(id).orElseThrow();
        r.setKind(kind);
        Job j = r.getJobId() == null ? null : jobs.findById(r.getJobId()).orElse(null);
        if (r.getState() != InboxReply.State.SENT && j != null) { // the reply follows what you said the email means
            r.setDraft(draft(kind, r, j, profiles.get()));
            r.setState(r.getDraft() == null ? InboxReply.State.DONE : InboxReply.State.NEW);
        }
        replies.save(r);
        track(kind, new Match(j, null, r.getMatchedBy()));
    }

    /**
     * Sends every drafted reply waiting in "To answer", 4 seconds apart. Drafts that still have a [Please answer: …]
     * line are left for you. Returns {sent, left with a question, failed}.
     */
    public int[] sendAllDrafts() {
        int sent = 0, open = 0, failed = 0;
        for (InboxReply r : replies.findAllByOrderByReceivedAtDesc()) {
            if (r.getState() != InboxReply.State.NEW || r.getDraft() == null || r.getDraft().isBlank()) continue;
            if (r.getDraft().contains("[Please answer")) { open++; continue; }
            try {
                if (sent > 0) Thread.sleep(4000);
                send(r.getId(), null);
                sent++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            } catch (Exception e) {
                failed++;
            }
        }
        return new int[] {sent, open, failed};
    }

    /** Reads every unanswered email again and rewrites its reply (your edits to those drafts are replaced). */
    public int redraftOpen() {
        Profile p = profiles.get();
        int n = 0;
        for (InboxReply r : replies.findAllByOrderByReceivedAtDesc()) {
            if (r.getState() != InboxReply.State.NEW || r.getJobId() == null) continue;
            Job j = jobs.findById(r.getJobId()).orElse(null);
            if (j == null) continue;
            ReplyKind kind = ReplyClassifier.classify(r.getSubject(), r.getBody());
            r.setKind(kind);
            r.setDraft(draft(kind, r, j, p));
            r.setState(r.getDraft() == null ? InboxReply.State.DONE : InboxReply.State.NEW);
            replies.save(r);
            n++;
        }
        return n;
    }

    // ---- helpers

    static String text(Part part) throws Exception {
        if (part.isMimeType("text/plain")) return String.valueOf(part.getContent());
        if (part.isMimeType("text/html")) return Jsoup.parse(String.valueOf(part.getContent())).wholeText().replaceAll("\\n\\s*\\n+", "\n\n").strip();
        if (part.isMimeType("multipart/*")) {
            Multipart mp = (Multipart) part.getContent();
            String html = null;
            for (int i = 0; i < mp.getCount(); i++) {
                Part sub = mp.getBodyPart(i);
                if (Part.ATTACHMENT.equalsIgnoreCase(sub.getDisposition())) continue;
                if (sub.isMimeType("text/plain")) return String.valueOf(sub.getContent());
                String t = text(sub);
                if (html == null && !t.isBlank()) html = t;
            }
            return html == null ? "" : html;
        }
        return "";
    }

    static String domain(String email) {
        if (email == null || !email.contains("@")) return null;
        String d = email.substring(email.indexOf('@') + 1).strip().toLowerCase(Locale.ROOT);
        String[] parts = d.split("\\.");
        return parts.length <= 2 ? d : parts[parts.length - 2].length() <= 3 && parts[parts.length - 1].length() == 2
                ? parts[parts.length - 3] + "." + parts[parts.length - 2] + "." + parts[parts.length - 1]
                : parts[parts.length - 2] + "." + parts[parts.length - 1];
    }

    /** "ThinkNovaa Pvt. Ltd." → "thinknovaa": lowercase words without company suffixes. */
    static String name(String company) {
        if (company == null) return "";
        return company.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ")
                .replaceAll("\\b(private|pvt|limited|ltd|llp|llc|inc|technologies|technology|solutions|software|services|india|corp|co)\\b", " ")
                .replaceAll("\\s+", " ").strip();
    }


    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    private static String cut(String s, int max) {
        return s == null ? null : s.length() > max ? s.substring(0, max) : s;
    }
}
