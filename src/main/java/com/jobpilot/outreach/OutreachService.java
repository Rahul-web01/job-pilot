package com.jobpilot.outreach;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.tailor.OllamaClient;
import com.jobpilot.tailor.PdfService;

/**
 * Writes short, personal emails to HR / hiring contacts and sends them when you press Send.
 * Nothing is ever sent automatically.
 */
@Service
public class OutreachService {

    private static final Logger log = LoggerFactory.getLogger(OutreachService.class);
    public static final Duration FOLLOW_UP_AFTER = Duration.ofDays(6);

    private final OutreachEmailRepository emails;
    private final ContactRepository contacts;
    private final JobRepository jobs;
    private final ProfileService profiles;
    private final OllamaClient ollama;
    private final MailService mail;
    private final PdfService pdfs;

    public OutreachService(OutreachEmailRepository emails, ContactRepository contacts, JobRepository jobs,
            ProfileService profiles, OllamaClient ollama, MailService mail, PdfService pdfs) {
        this.emails = emails;
        this.contacts = contacts;
        this.jobs = jobs;
        this.profiles = profiles;
        this.ollama = ollama;
        this.mail = mail;
        this.pdfs = pdfs;
    }

    public long sentToday() {
        Instant startOfDay = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant();
        return emails.countBySentAtAfter(startOfDay);
    }

    /** Creates a draft for a contact and lets the local AI write it in the background. */
    public OutreachEmail startDraft(long contactId) {
        return startDraft(contactId, false);
    }

    /**
     * {@code instant}: written at once from your resume and the job (no waiting for the local AI), used for "Draft
     * all": 100 drafts are ready in seconds instead of an hour.
     */
    public OutreachEmail startDraft(long contactId, boolean instant) {
        Contact c = contacts.findById(contactId).orElseThrow();
        if (Domains.jobSiteAddress(c.getEmail())) {
            throw new IllegalStateException(c.getEmail() + " belongs to a job site, not the hiring company.");
        }
        Job job = jobs.findById(c.getJobId()).orElseThrow();
        Profile p = profiles.get();
        OutreachEmail e = new OutreachEmail();
        e.setJobId(job.getId());
        e.setContactId(c.getId());
        e.setToEmail(c.getEmail());
        e.setToName(c.getName());
        e.setSubject(DraftWriter.subject(job, p));
        e.setStatus(OutreachStatus.DRAFTING);
        e.setCreatedAt(Instant.now());
        OutreachEmail saved = emails.save(e);
        Thread.ofVirtual().name("outreach-" + saved.getId()).start(() -> {
            // at most 2 drafts ask the local AI at once: 100 at a time would only make each wait (and time out)
            try {
                WRITERS.acquire();
            } catch (InterruptedException ie) {
                Thread.currentThread().interrupt();
                return;
            }
            try {
                write(saved.getId(), instant);
            } finally {
                WRITERS.release();
            }
        });
        return saved;
    }

    private static final java.util.concurrent.Semaphore WRITERS = new java.util.concurrent.Semaphore(2);

    private void write(long emailId, boolean instant) {
        OutreachEmail e = emails.findById(emailId).orElseThrow();
        Job job = jobs.findById(e.getJobId()).orElseThrow();
        Contact c = contacts.findById(e.getContactId()).orElse(null);
        Profile p = profiles.get();
        if (instant || !p.isAiWriting()) { // instant: no waiting for the local AI
            e.setBody(compose(c, job, p, DraftWriter.middle(job, p, about(job))));
            e.setStatus(OutreachStatus.DRAFT);
            e.setError(null);
            emails.save(e);
            return;
        }
        try {
            String middle = ollama.generate(p, prompt(job, c, p, about(job)), 260);
            e.setBody(compose(c, job, p, cleanMiddle(middle)));
            e.setStatus(OutreachStatus.DRAFT);
            e.setError(null);
        } catch (Exception ex) {
            log.warn("Drafting email {} failed", emailId, ex);
            // Fall back to a plain template so you can still edit and send
            e.setBody(compose(c, job, p, DraftWriter.middle(job, p, about(job))));
            e.setStatus(OutreachStatus.DRAFT);
            e.setError("Simple template (the local AI didn't answer): check it before sending.");
        }
        emails.save(e);
    }

    /* A short, polite follow-up in the same email thread. No AI needed. */
    /** True when this sent email already has a follow-up (drafted or sent): one follow-up per email. */
    public boolean hasFollowUp(long emailId) {
        return emails.existsByFollowUpOfId(emailId);
    }

    public OutreachEmail draftFollowUp(long emailId) {
        OutreachEmail original = emails.findById(emailId).orElseThrow();
        Job job = jobs.findById(original.getJobId()).orElseThrow();
        Profile p = profiles.get();
        OutreachEmail f = new OutreachEmail();
        f.setJobId(original.getJobId());
        f.setContactId(original.getContactId());
        f.setToEmail(original.getToEmail());
        f.setToName(original.getToName());
        f.setFollowUpOfId(original.getId());
        f.setSubject(original.getSubject().startsWith("Re: ") ? original.getSubject() : "Re: " + original.getSubject());
        f.setAttachResume(false);
        String when = original.getSentAt() == null ? "earlier"
                : "on " + java.time.format.DateTimeFormatter.ofPattern("d MMM").format(original.getSentAt().atZone(java.time.ZoneId.systemDefault()));
        f.setBody(greeting(original.getToName(), job) + "\n\n"
                + "Just following up on my email " + when + " about the " + job.getTitle() + " role at " + job.getCompany() + ". "
                + "I'm still very interested and would be glad to share anything else that helps. "
                // one concrete point from the resume that fits this job: a reason to reply, not just a reminder
                + followUpProof(p, job)
                + "If someone else handles this hiring, I'd be grateful if you could point me to them.\n\n"
                + signature(p));
        f.setStatus(OutreachStatus.DRAFT);
        f.setCreatedAt(Instant.now());
        return emails.save(f);
    }

    private static String followUpProof(Profile p, Job job) {
        String proof = DraftWriter.proof(p.getResumeText(), job.getDescription());
        return proof == null || proof.isBlank() ? "" : "In case it's useful: " + proof.strip() + (proof.strip().endsWith(".") ? " " : ". ");
    }

    public void saveDraft(long emailId, String subject, String body, boolean attachResume) {
        OutreachEmail e = emails.findById(emailId).orElseThrow();
        if (e.getStatus() == OutreachStatus.SENT || e.getStatus() == OutreachStatus.REPLIED) {
            return;
        }
        e.setSubject(subject.strip());
        e.setBody(body.replace("\r", "").strip());
        e.setAttachResume(attachResume);
        emails.save(e);
    }

    /** Sends one draft. Throws with a message for the page if it can't. */
    public void send(long emailId) {
        OutreachEmail e = emails.findById(emailId).orElseThrow();
        if (e.getStatus() != OutreachStatus.DRAFT && e.getStatus() != OutreachStatus.FAILED) {
            throw new IllegalStateException("This email was already sent.");
        }
        if (Domains.jobSiteAddress(e.getToEmail())) {
            throw new IllegalStateException(e.getToEmail() + " belongs to a job site, not the hiring company. Not sent.");
        }
        if (e.getFollowUpOfId() == null && emails.findAllByOrderByIdDesc().stream().anyMatch(x -> x.getStatus() == OutreachStatus.SENT
                && x.getFollowUpOfId() == null && x.getToEmail().equalsIgnoreCase(e.getToEmail()))) {
            throw new IllegalStateException("You already emailed " + e.getToEmail() + ". Not sent twice.");
        }
        Profile p = profiles.get();
        if (!p.canSendEmail()) {
            throw new IllegalStateException("Add your Gmail address and App Password on the Profile tab first.");
        }
        if (sentToday() >= p.getDailySendLimitOrDefault()) {
            int limit = p.getDailySendLimitOrDefault();
            throw new IllegalStateException("You've reached today's limit of " + limit + (limit == 1 ? " email" : " emails")
                    + ". Sending lots of cold email in a day gets Gmail accounts flagged, so try again tomorrow.");
        }
        // ask their mail server first (nothing is sent): an address that doesn't exist would only bounce
        if (MailboxCheck.check(e.getToEmail()) == MailboxCheck.Result.MISSING) {
            e.setStatus(OutreachStatus.FAILED);
            e.setError("Bounced: the address doesn't exist (their mail server said so before sending, so nothing was sent).");
            emails.save(e);
            contacts.findByEmailIgnoreCase(e.getToEmail()).forEach(contacts::delete);
            throw new IllegalStateException(e.getError());
        }
        Job job = jobs.findById(e.getJobId()).orElseThrow();
        String inReplyTo = null;
        if (e.getFollowUpOfId() != null) {
            inReplyTo = emails.findById(e.getFollowUpOfId()).map(OutreachEmail::getMessageId).orElse(null);
        }
        try {
            String messageId = mail.send(p, e.getToEmail(), e.getToName(), e.getSubject(), e.getBody(),
                    e.isAttachResume() ? attachments(job, p) : java.util.List.of(), inReplyTo);
            e.setMessageId(messageId);
            e.setSentAt(Instant.now());
            e.setStatus(OutreachStatus.SENT);
            e.setError(null);
            // a job whose form was submitted stays in Applied; emailing HR shows on the job and in Outreach
            if (job.getStatus().ordinal() < JobStatus.EMAILED.ordinal() && job.getFormAppliedAt() == null) {
                job.setStatus(JobStatus.EMAILED);
                job.setStatusChangedAt(Instant.now());
                jobs.save(job);
            }
        } catch (Exception ex) {
            e.setStatus(OutreachStatus.FAILED);
            e.setError(friendly(ex));
        }
        emails.save(e);
        if (e.getStatus() == OutreachStatus.FAILED) {
            throw new IllegalStateException(e.getError());
        }
    }

    public void markReplied(long emailId) {
        OutreachEmail e = emails.findById(emailId).orElseThrow();
        e.setStatus(OutreachStatus.REPLIED);
        emails.save(e);
    }

    public void delete(long emailId) {
        emails.findById(emailId).ifPresent(e -> {
            if (e.getStatus() != OutreachStatus.SENT && e.getStatus() != OutreachStatus.REPLIED) {
                emails.delete(e);
            }
        });
    }

    /** After this long a follow-up looks odd rather than keen: such emails are left alone. */
    public static final Duration FOLLOW_UP_UNTIL = Duration.ofDays(30);

    /**
     * Sent emails worth one polite follow-up: no reply and no follow-up yet, sent 6 to 30 days ago, to the company
     * itself (not a job site's address, not an address that was later found to belong to another job), and the job
     * isn't already rejected or moving (interview, offer).
     */
    public boolean followUpDue(OutreachEmail e) {
        if (e.getStatus() != OutreachStatus.SENT || e.isFollowUp() || e.getSentAt() == null
                || !e.getSentAt().isBefore(Instant.now().minus(FOLLOW_UP_AFTER))
                || e.getSentAt().isBefore(Instant.now().minus(FOLLOW_UP_UNTIL))
                || Domains.jobSiteAddress(e.getToEmail())
                || emails.existsByFollowUpOfId(e.getId())) {
            return false;
        }
        // its address was removed as wrongly copied from another job: a second email there would repeat the mistake
        if (e.getContactId() != null && contacts.findById(e.getContactId()).isEmpty()) {
            return false;
        }
        return jobs.findById(e.getJobId()).map(j -> j.getStatus() != JobStatus.REJECTED && j.getStatus() != JobStatus.INTERVIEW
                && j.getStatus() != JobStatus.OFFER).orElse(false);
    }

    /** "Write follow-ups for all": one follow-up draft for every email that's due. Returns how many. */
    public int draftAllFollowUps() {
        int n = 0;
        for (OutreachEmail e : emails.findAllByOrderByIdDesc()) {
            if (followUpDue(e)) {
                draftFollowUp(e.getId());
                n++;
            }
        }
        return n;
    }

    /** Follow-up drafts waiting to be sent. */
    public long followUpDrafts() {
        return emails.findAllByOrderByIdDesc().stream().filter(x -> x.getStatus() == OutreachStatus.DRAFT && x.isFollowUp()).count();
    }

    private Path resume(Job job, Profile p) {
        Path tailored = pdfs.file(job, PdfService.RESUME);
        return tailored != null ? tailored : profiles.originalResumePdf();
    }

    @org.springframework.beans.factory.annotation.Autowired
    @org.springframework.context.annotation.Lazy
    private com.jobpilot.tailor.TailorService tailor;

    /** This job's tailored resume and cover letter (tailored now if it wasn't yet: instant unless the AI writes). */
    private java.util.List<MailService.Attachment> attachments(Job job, Profile p) {
        if (job.getTailorState() != com.jobpilot.job.TaskState.DONE && !p.isAiWriting() && tailor.problem(p) == null) {
            tailor.tailorNow(job.getId());
            job = jobs.findById(job.getId()).orElse(job);
        }
        java.util.List<MailService.Attachment> out = new java.util.ArrayList<>();
        MailService.Attachment r = resumeAttachment(job, p);
        if (r != null) out.add(r);
        Path letter = pdfs.file(job, PdfService.COVER_LETTER);
        if (letter != null) out.add(new MailService.Attachment(letter, PdfService.niceName(p, job, "Cover Letter")));
        return out;
    }

    /**
     * Jobs worth an email: applied ones, and shortlisted/tailored ones and ones whose form needs you (a sign-up, a robot
     * check): there the email is your application.
     */
    public static final java.util.List<JobStatus> EMAILABLE = java.util.List.of(JobStatus.APPLIED, JobStatus.TAILORED, JobStatus.SHORTLISTED, JobStatus.PROSPECT, JobStatus.NEEDS_YOU);

    static final int MAX_WAITING_DRAFTS = 10_000;

    /** data/outreach-paused exists: no new email scraping or drafting until it's deleted (Send all still works). */
    public static boolean paused() {
        return java.nio.file.Files.exists(com.jobpilot.DataDir.get().resolve("outreach-paused"));
    }

    /* Drafts an email to the best address found for every applied job that has no email yet. Returns how many. */
    /**
     * Every 10 minutes: drafts emails for jobs whose HR address was found (published or confirmed by its mail server),
     * so there are always drafts waiting. Nothing is sent: you read them and press Send all.
     */
    @org.springframework.scheduling.annotation.Scheduled(initialDelay = 3 * 60_000, fixedDelay = 10 * 60_000)
    public void autoDraft() {
        if (paused()) return;
        try {
            long waiting = emails.findAllByOrderByIdDesc().stream()
                    .filter(x -> x.getStatus() == OutreachStatus.DRAFT || x.getStatus() == OutreachStatus.DRAFTING).count();
            if (waiting < MAX_WAITING_DRAFTS) { // a big batch ready to read; still nothing goes out until you press Send all
                int n = draftAll((int) (MAX_WAITING_DRAFTS - waiting));
                if (n > 0) log.info("Auto-draft: writing {} emails for you to read", n);
            }
        } catch (Exception e) {
            log.warn("Auto-draft failed: {}", e.getMessage());
        }
    }

    static final java.util.regex.Pattern HIRING_INBOX = java.util.regex.Pattern.compile(
            "^(hr|hrd|hr\\.[a-z]+|careers?|jobs?|recruit[a-z]*|talent[a-z]*|hiring|people|humanresources|resume|cv|apply|placements?|info|contact|hello|team|office|admin)[0-9._-]*@");

    public int draftAll() {
        return draftAll(Integer.MAX_VALUE);
    }

    /** Drafts for at most {@code limit} jobs, instantly. Returns how many. */
    public int draftAll(int limit) {
        if (paused()) return 0;
        int n = 0;
        for (Contact c : readyToDraft(limit).values()) {
            startDraft(c.getId(), true);
            n++;
        }
        return n;
    }

    /**
     * Jobs that "Draft all" would write to, each with the address it would use. The Outreach page counts exactly
     * these, so the number shown is the number drafted.
     */
    public java.util.Map<Job, Contact> readyToDraft(int limit) {
        java.util.Set<Long> done = new java.util.HashSet<>();
        java.util.Set<String> addressed = new java.util.HashSet<>();
        emails.findAll().forEach(x -> {
            done.add(x.getJobId());
            addressed.add(x.getToEmail().toLowerCase(Locale.ROOT));
        });
        java.util.Map<Job, Contact> out = new java.util.LinkedHashMap<>();
        for (Job j : jobs.findByStatusInOrderByStatusChangedAtDesc(EMAILABLE)) {
            if (out.size() >= limit) break;
            if (done.contains(j.getId())) continue;
            // the best real company address not written to before (one email per company, not one per job)
            var best = contacts.findByJobIdOrderByConfidenceDescIdAsc(j.getId()).stream()
                    .filter(c -> !Domains.jobSiteAddress(c.getEmail()))
                    // guessed inboxes (careers@, hr@) bounced for 94 of 223 emails: bulk drafts use only published addresses
                    .filter(c -> c.getSource() != ContactSource.GUESSED)
                    // only a company's hiring or general inbox: never a person's own address, support or sales desks
                    .filter(c -> HIRING_INBOX.matcher(c.getEmail().toLowerCase(Locale.ROOT)).find())
                    .filter(c -> !addressed.contains(c.getEmail().toLowerCase(Locale.ROOT)))
                    .findFirst();
            if (best.isPresent()) {
                addressed.add(best.get().getEmail().toLowerCase(Locale.ROOT));
                out.put(j, best.get());
            }
        }
        return out;
    }

    private final java.util.concurrent.atomic.AtomicBoolean sending = new java.util.concurrent.atomic.AtomicBoolean();

    /**
     * Sends every draft you've reviewed, a few seconds apart, up to today's limit, in the background.
     * Returns how many will go out now.
     */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BouncedAddresses bouncedList;

    /** What the last Send all did, for the Outreach page. */
    private volatile String sendAllNote;

    public String sendAllNote() {
        return sendAllNote;
    }

    /**
     * Asks each draft's mail server whether the address exists (nothing is sent): drafts to addresses that don't exist
     * are deleted with their contact; guessed addresses the server confirms become trusted. Returns how many were removed.
     */
    public int cleanDrafts() {
        int removed = 0;
        for (OutreachEmail x : emails.findAllByOrderByIdDesc()) {
            if (x.getStatus() != OutreachStatus.DRAFT) continue;
            MailboxCheck.Result r = MailboxCheck.check(x.getToEmail());
            if (r == MailboxCheck.Result.MISSING || Domains.jobSiteAddress(x.getToEmail())) {
                if (r == MailboxCheck.Result.MISSING && bouncedList != null) bouncedList.add(x.getToEmail());
                emails.delete(x);
                contacts.findByEmailIgnoreCase(x.getToEmail()).forEach(contacts::delete);
                removed++;
            } else if (r == MailboxCheck.Result.EXISTS && x.getContactId() != null) {
                contacts.findById(x.getContactId()).filter(c -> c.getSource() == ContactSource.GUESSED).ifPresent(c -> {
                    c.setSource(ContactSource.VERIFIED);
                    c.setConfidence(ContactSource.VERIFIED.getConfidence());
                    contacts.save(c);
                });
            }
        }
        return removed;
    }

    /** A draft Send all may send: a published or confirmed address, or one at a company that accepts every address. */
    private boolean safeToSend(OutreachEmail x) {
        boolean guessed = x.getContactId() != null && contacts.findById(x.getContactId())
                .map(c -> c.getSource() == ContactSource.GUESSED).orElse(false);
        if (!guessed) return true;
        MailboxCheck.Result r = MailboxCheck.check(x.getToEmail());
        return r == MailboxCheck.Result.EXISTS || r == MailboxCheck.Result.CATCH_ALL;
    }

    /** One press of Send all sends at most this many, even if today's limit allows more. */
    static final int MAX_PER_SEND_ALL = 100;

    /** How many emails the next press of Send all sends: the drafts, at most 100, within what's left of today's limit. */
    public int nextSendAllSize() {
        long drafts = emails.findAllByOrderByIdDesc().stream().filter(x -> x.getStatus() == OutreachStatus.DRAFT).count();
        return (int) Math.max(0, Math.min(Math.min(drafts, MAX_PER_SEND_ALL), profiles.get().getDailySendLimitOrDefault() - sentToday()));
    }

    public int sendAll() {
        return sendAll(x -> true);
    }

    /** "Send all follow-ups": only the follow-up drafts, the same way (checked, 20-40 s apart, within today's limit). */
    public int sendAllFollowUps() {
        return sendAll(OutreachEmail::isFollowUp);
    }

    private int sendAll(java.util.function.Predicate<OutreachEmail> which) {
        Profile p = profiles.get();
        long drafts = emails.findAllByOrderByIdDesc().stream().filter(x -> x.getStatus() == OutreachStatus.DRAFT).filter(which).count();
        if (sending.get()) {
            return -1;
        }
        if (drafts == 0 || !p.canSendEmail() || sentToday() >= p.getDailySendLimitOrDefault() || !sending.compareAndSet(false, true)) {
            return 0;
        }
        sendAllNote = "Checking each address with its mail server, then sending…";
        Thread.ofVirtual().name("send-all").start(() -> {
            int sent = 0, failed = 0, held = 0, removed = 0;
            try {
                removed = cleanDrafts();
                java.util.List<OutreachEmail> ready = emails.findAllByOrderByIdDesc().stream()
                        .filter(x -> x.getStatus() == OutreachStatus.DRAFT).filter(which).toList();
                java.util.List<Long> ids = new java.util.ArrayList<>();
                for (OutreachEmail x : ready) {
                    if (safeToSend(x)) ids.add(x.getId()); else held++;
                }
                ids = ids.subList(0, (int) Math.min(Math.min(ids.size(), MAX_PER_SEND_ALL), Math.max(0, p.getDailySendLimitOrDefault() - sentToday())));
                for (Long id : ids) {
                    try {
                        send(id);
                        sent++;
                        sendAllNote = "Sending… " + sent + " sent so far.";
                        Thread.sleep(java.util.concurrent.ThreadLocalRandom.current().nextLong(20_000, 40_001)); // 20-40 s apart: a burst of cold email gets Gmail accounts flagged
                    } catch (InterruptedException ie) {
                        return;
                    } catch (Exception ex) {
                        failed++;
                        log.warn("Sending email {} failed: {}", id, ex.getMessage());
                        if (String.valueOf(ex.getMessage()).contains("today's limit")) break;
                        if (String.valueOf(ex.getMessage()).contains("Couldn't reach Gmail")) { // a network blip: one retry
                            try { Thread.sleep(15000); send(id); sent++; failed--; } catch (Exception again) { /* stays failed */ }
                        }
                    }
                }
            } finally {
                sendAllNote = "Last Send all: " + sent + " sent" + (failed > 0 ? ", " + failed + " failed" : "")
                        + (removed > 0 ? ", " + removed + " drafts deleted (address doesn't exist)" : "")
                        + (held > 0 ? ", " + held + " kept (their mail server wouldn't say if the address exists)" : "") + ".";
                sending.set(false);
            }
        });
        return (int) drafts;
    }

    private MailService.Attachment resumeAttachment(Job job, Profile p) {
        Path path = resume(job, p);
        return path == null ? null : new MailService.Attachment(path, PdfService.niceName(p, job, "Resume"));
    }

    static String subject(Job job, Profile p) {
        String who = p.getFullName().isBlank() ? "" : " – " + p.getFullName();
        return "Application: " + job.getTitle() + who;
    }

    static String greeting(String toName, Job job) {
        if (toName != null && !toName.isBlank()) {
            return "Hi " + toName.strip().split("\\s+")[0] + ",";
        }
        return "Hi " + job.getCompany() + " team,";
    }

    /** Greeting + AI-written middle + signature + a polite opt-out line. */
    static String compose(Contact c, Job job, Profile p, String middle) {
        return greeting(c == null ? null : c.getName(), job) + "\n\n" + middle.strip() + "\n\n" + signature(p)
                + "\n\nP.S. If you're not the right person for this, I'd be grateful if you could point me to them. "
                + "And if you'd prefer I don't follow up, just say so.";
    }

    static String signature(Profile p) {
        StringBuilder s = new StringBuilder("Best regards,\n").append(p.getFullName());
        if (p.getPhone() != null && !p.getPhone().isBlank()) {
            s.append("\n").append(p.getPhone());
        }
        if (p.getLinkedinUrl() != null && !p.getLinkedinUrl().isBlank()) {
            s.append("\n").append(p.getLinkedinUrl());
        }
        return s.toString();
    }

    private static String prompt(Job job, Contact c, Profile p, String about) {
        String to = c != null && c.getRole() != null ? "a " + c.getRole() : "the hiring team";
        return """
                JOB: %s at %s (%s)
                WHAT THE COMPANY SAYS ABOUT ITSELF: %s
                JOB DESCRIPTION:
                %s

                CANDIDATE: %s
                CANDIDATE RESUME:
                %s

                Use ONLY facts from the resume. Never invent employers, titles, years, numbers or skills.
                Reply with the text only: no greeting, no sign-off, no subject line, no notes.

                Write the middle of a short cold email from the candidate to %s at %s, in 2 short paragraphs,
                70-110 words in total. It must be written for THIS company only:
                Paragraph 1: interest in this role, plus one concrete thing about what this company does or builds
                (from the company description or the job description), in your own words.
                Paragraph 2: the one resume project or internship that best matches this job's main requirement,
                with its concrete result, then a polite ask to consider the attached resume.
                Don't start with "I am writing to" or "I hope this finds you well". No flattery, no clichés.
                """.formatted(job.getTitle(), job.getCompany(), job.getLocation(),
                about == null || about.isBlank() ? "(unknown)" : about,
                cut(job.getDescription(), 4000), p.getFullName(), cut(p.getResumeText(), 6000), to, job.getCompany());
    }

    static String cleanMiddle(String s) {
        String out = s.replace("\r", "").strip();
        out = out.replaceFirst("(?is)^\\s*(here(?:'s| is)[^\\n]*?:)\\s*", "");
        // drop a greeting or sign-off the model added anyway
        out = out.replaceFirst("(?i)^(hi|hello|dear)[^\\n]*\\n+", "");
        out = out.replaceFirst("(?is)\\n+(best|kind|warm)?\\s*regards.*$", "");
        out = out.replaceFirst("(?is)\\n+(thanks|thank you|sincerely|cheers)[,!.]?\\s*\\n.*$", "");
        return out.strip();
    }

    /** The company's own description from its website (meta description), fetched once and kept on the job. */
    String about(Job job) {
        if (job.getCompanyAbout() != null) {
            return job.getCompanyAbout();
        }
        String about = "";
        String domain = job.getCompanyDomain();
        if (domain != null && !domain.isBlank() && !Domains.jobSiteAddress("x@" + domain)) {
            try {
                var doc = org.jsoup.Jsoup.connect("https://" + domain).timeout(8000).followRedirects(true)
                        .userAgent("Mozilla/5.0 (JobPilot personal job search)").get();
                for (String q : new String[] { "meta[name=description]", "meta[property=og:description]" }) {
                    var el = doc.selectFirst(q);
                    if (el != null && el.attr("content").strip().length() >= 15) {
                        about = el.attr("content").strip();
                        break;
                    }
                }
            } catch (java.io.IOException | IllegalArgumentException e) {
                log.debug("No description for {}: {}", domain, e.getMessage());
            }
        }
        job.setCompanyAbout(about);
        jobs.save(job);
        return about;
    }

    /** Rewrites every unsent draft with the current writer (company-specific text, new subject). */
    public int redraftAll() {
        int n = 0;
        Profile p = profiles.get();
        for (OutreachEmail e : emails.findByStatusOrderByCreatedAtDesc(OutreachStatus.DRAFT)) {
            if (e.getFollowUpOfId() != null) {
                continue; // follow-ups keep their own short text
            }
            Job job = jobs.findById(e.getJobId()).orElse(null);
            if (job == null) {
                continue;
            }
            Contact c = e.getContactId() == null ? null : contacts.findById(e.getContactId()).orElse(null);
            e.setSubject(DraftWriter.subject(job, p));
            e.setBody(compose(c, job, p, DraftWriter.middle(job, p, about(job))));
            e.setError(null);
            emails.save(e);
            n++;
        }
        return n;
    }

    private static String friendly(Exception ex) {
        String m = String.valueOf(ex.getMessage()).toLowerCase(Locale.ROOT);
        if (m.contains("535") || m.contains("authentication") || m.contains("username and password")) {
            return "Gmail rejected the login. Use a Gmail App Password (not your normal password) and check the address.";
        }
        if (m.contains("connect") || m.contains("timed out") || m.contains("unknownhost")) {
            return "Couldn't reach Gmail. Check your internet connection and try again.";
        }
        if (m.contains("invalid address") || m.contains("addressexception")) {
            return "That email address isn't valid.";
        }
        return "Sending failed: " + ex.getMessage();
    }

    private static String cut(String s, int max) {
        if (s == null) {
            return "";
        }
        return s.length() <= max ? s : s.substring(0, max) + "\n[...]";
    }

    public List<OutreachEmail> forJob(long jobId) {
        return emails.findByJobIdOrderByIdAsc(jobId);
    }
}
