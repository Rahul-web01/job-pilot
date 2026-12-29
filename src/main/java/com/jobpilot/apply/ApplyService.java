package com.jobpilot.apply;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.TaskState;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.tailor.OllamaClient;
import com.jobpilot.tailor.PdfService;
import com.microsoft.playwright.Browser;
import com.microsoft.playwright.BrowserType;
import com.microsoft.playwright.Page;
import com.microsoft.playwright.Playwright;
import com.microsoft.playwright.options.AriaRole;

import jakarta.annotation.PreDestroy;

/**
 * Prepares the answers for a job's application, to copy into the form in your own browser: your details,
 * and each question read from the real form (in a hidden browser) with its answer. Sites check that a real
 * person submits, so applying happens in your normal browser, never in one JobPilot controls.
 * <p>
 * It can still fill a form in a Chrome window it opens, but many sites then refuse the Submit.
 */
@Service
public class ApplyService {

    private static final Logger log = LoggerFactory.getLogger(ApplyService.class);
    private static final List<String> CHROME_PATHS = List.of(
            "/usr/bin/google-chrome", "/usr/bin/google-chrome-stable",
            "/Applications/Google Chrome.app/Contents/MacOS/Google Chrome",
            "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe",
            "C:\\Program Files (x86)\\Google\\Chrome\\Application\\chrome.exe");

    /** Playwright objects must only be used from one thread. */
    private final ExecutorService browserThread = Executors.newSingleThreadExecutor(r -> new Thread(r, "browser"));
    private final JobRepository jobs;
    private final ProfileService profiles;
    private final PdfService pdfs;
    private final OllamaClient ollama;
    private final boolean headless;
    private Playwright playwright;
    private Browser browser;
    /** Hidden browser that only reads forms. */
    private Browser reader;
    private final tools.jackson.databind.json.JsonMapper json = tools.jackson.databind.json.JsonMapper.builder().build();

    public ApplyService(JobRepository jobs, ProfileService profiles, PdfService pdfs, OllamaClient ollama,
            @Value("${jobpilot.browser-headless:false}") boolean headless) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.pdfs = pdfs;
        this.ollama = ollama;
        this.headless = headless;
    }

    public static boolean chromeInstalled() {
        return CHROME_PATHS.stream().anyMatch(p -> Files.exists(Path.of(p)));
    }

    /* The page with the actual form for this job. */
    /**
     * Workable shows the job first; its form opens behind "Apply now". Optional cookies are declined
     * on the way (only "Decline all" is ever clicked, never "Accept").
     */
    static void openWorkableForm(Page page) {
        try {
            var decline = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Decline all"));
            if (decline.count() > 0) {
                decline.first().click();
            }
            var apply = page.getByRole(AriaRole.BUTTON, new Page.GetByRoleOptions().setName("Apply now"));
            if (apply.count() > 0) {
                apply.first().click();
                page.waitForTimeout(2000);
            }
        } catch (RuntimeException e) {
            log.debug("Workable form may already be open: {}", e.getMessage());
        }
    }

    /**
     * Sites whose application forms Auto-fill knows how to open and fill. SmartRecruiters is searched but not filled:
     * its bot protection blocks automated Chrome, so you open those forms in your own browser.
     */
    public static final java.util.Set<String> AUTO_FILL_SOURCES =
            java.util.Set.of("greenhouse", "lever", "ashby", "workable", "keka");

    public static boolean canAutoFill(Job job) {
        return job != null && AUTO_FILL_SOURCES.contains(job.getSource());
    }

    public static String applyUrl(Job job) {
        String id = job.getExternalKey().substring(job.getExternalKey().indexOf(':') + 1);
        if ("greenhouse".equals(job.getSource()) && job.getBoard() != null) {
            return "https://job-boards.greenhouse.io/embed/job_app?for=" + job.getBoard() + "&token=" + id;
        }
        if ("lever".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/apply")) {
            return job.getUrl() + "/apply";
        }
        if ("ashby".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/application")) {
            return job.getUrl() + "/application";
        }
        if ("pinpoint".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/applications/new")) {
            return job.getUrl() + "/applications/new";
        }
        if ("rippling".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/apply")) {
            return job.getUrl() + "/apply";
        }
        if ("recruitee".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/c/new")) {
            return job.getUrl() + "/c/new";
        }
        if ("breezy".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/apply")) {
            return job.getUrl() + "/apply";
        }
        if ("manatal".equals(job.getSource()) && job.getUrl() != null && !job.getUrl().endsWith("/apply")) {
            return job.getUrl() + "/apply";
        }
        if ("keka".equals(job.getSource()) && job.getUrl() != null) {
            return job.getUrl().replace("/careers/jobdetails/", "/careers/applyjob/");
        }
        if ("smartrecruiters".equals(job.getSource()) && job.getBoard() != null) {
            return "https://jobs.smartrecruiters.com/oneclick-ui/company/" + job.getBoard() + "/publication/" + id
                    + "?dcr_ci=" + job.getBoard();
        }
        return job.getUrl();
    }

    // ---- Answers to copy ----

    /** One question as the JobPilot browser extension read it from a form open in your own browser. */
    public record FormField(String label, String kind, boolean required, List<String> options) {
    }

    /**
     * Answers for the questions on a form you have open in your own browser. Answers the AI already wrote while
     * preparing this job are reused; new required open questions are written by the AI only when {@code useAi}.
     */
    public List<AnswerSheet.Item> answerFields(Job job, List<FormField> fields, boolean useAi) {
        Profile profile = profiles.get();
        QuestionAnswerer answerer = new QuestionAnswerer(profile, job);
        Map<String, AnswerSheet.Item> written = new java.util.HashMap<>();
        AnswerSheet prepared = sheet(job);
        if (prepared != null) {
            for (AnswerSheet.Item i : prepared.form()) {
                if (i.kind() == AnswerSheet.Kind.AI && i.answer() != null) {
                    written.put(QuestionAnswerer.norm(i.question()), i);
                }
            }
        }
        List<AnswerSheet.Item> out = new java.util.ArrayList<>();
        int aiBudget = 4; // each AI answer takes a while: enough for one form
        for (FormField f : fields) {
            if (f.label() == null || f.label().isBlank()) {
                out.add(AnswerSheet.Item.of("", null, AnswerSheet.Kind.YOU, f.required()));
                continue;
            }
            AnswerSheet.Item earlier = written.get(QuestionAnswerer.norm(f.label()));
            if (earlier != null) {
                out.add(new AnswerSheet.Item(f.label(), earlier.answer(), AnswerSheet.Kind.AI, f.required(), List.of()));
                continue;
            }
            boolean ai = useAi && aiBudget > 0;
            AnswerSheet.Item item = ValueResolver.answerOne(profile, job, answerer,
                    ai ? (question, kind) -> aiAnswer(question, kind, job, profile) : null,
                    f.label(), f.kind() == null ? "text" : f.kind(), f.required(), f.options());
            if (item.kind() == AnswerSheet.Kind.AI) {
                aiBudget--;
            }
            out.add(item);
        }
        return out;
    }

    /** The prepared answers for this job, or null if there are none yet. */
    public AnswerSheet sheet(Job job) {
        if (job.getAnswerSheet() == null || job.getAnswerSheet().isBlank()) {
            return null;
        }
        try {
            return json.readValue(job.getAnswerSheet(), AnswerSheet.class);
        } catch (RuntimeException e) {
            log.warn("Could not read the answers of job {}", job.getId(), e);
            return null;
        }
    }

    public void prepareInBackground(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        if (job.getAnswersState() == TaskState.RUNNING) {
            return;
        }
        job.setAnswersState(TaskState.RUNNING);
        job.setAnswersMessage("Reading the application form and preparing your answers…");
        jobs.save(job);
        browserThread.submit(() -> prepare(jobId));
    }

    /** Prepares the answers now and waits (used by Autopilot). Returns true if it worked. */
    public boolean prepareNow(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        job.setAnswersState(TaskState.RUNNING);
        job.setAnswersMessage("Autopilot is preparing your answers…");
        jobs.save(job);
        try {
            var task = browserThread.submit(() -> prepare(jobId));
            try {
                task.get(6, java.util.concurrent.TimeUnit.MINUTES);
            } catch (java.util.concurrent.TimeoutException te) {
                task.cancel(true); // not left queued or running: the job would show "running" for good
                jobs.findById(jobId).ifPresent(j -> {
                    j.setAnswersState(TaskState.ERROR);
                    j.setAnswersMessage("Took longer than 6 minutes, so it was stopped. Try again.");
                    jobs.save(j);
                });
            }
        } catch (Exception e) {
            log.warn("Preparing answers for job {} failed", jobId, e);
        }
        return jobs.findById(jobId).map(j -> j.getAnswersState() == TaskState.DONE).orElse(false);
    }

    private void prepare(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        Profile profile = profiles.get();
        List<AnswerSheet.Item> form = List.of();
        boolean read = false;
        String problem = null;
        if (canAutoFill(job)) {
            Page page = null;
            try {
                page = reader().newPage();
                page.navigate(applyUrl(job));
                page.waitForLoadState();
                page.waitForTimeout(2500); // let React-based forms render
                if ("workable".equals(job.getSource())) {
                    openWorkableForm(page);
                }
                form = new FormFiller(page, profile, job, (question, kind) -> aiAnswer(question, kind, job, profile)).prepare();
                read = !form.isEmpty();
                if (!read) {
                    problem = "the form's questions couldn't be read";
                }
            } catch (Exception e) {
                log.warn("Reading the form of job {} failed", jobId, e);
                problem = "the form couldn't be opened (" + firstLine(e.getMessage()) + ")";
            } finally {
                if (page != null) {
                    try {
                        page.context().close();
                    } catch (RuntimeException ignored) {
                        // already closed
                    }
                }
            }
        } else {
            problem = "this site's form can't be read automatically";
        }
        AnswerSheet sheet = new AnswerSheet(details(profile, job), form, read);
        job.setAnswerSheet(json.writeValueAsString(sheet));
        job.setAnswersState(TaskState.DONE);
        long ai = form.stream().filter(i -> i.kind() == AnswerSheet.Kind.AI).count();
        job.setAnswersMessage(read
                ? "Answers ready for " + form.size() + " questions on the form" + (ai > 0 ? " (" + ai + " written by the AI: read them first)" : "")
                        + (sheet.forYou() > 0 ? "; " + sheet.forYou() + " left for you" : "") + "."
                : "Your details are ready to copy; " + problem + ", so check its questions yourself.");
        jobs.save(job);
    }

    /** Your details most forms ask for, from your Profile (only the ones you filled in). */
    static List<AnswerSheet.Item> details(Profile p, Job job) {
        List<AnswerSheet.Item> out = new java.util.ArrayList<>();
        add(out, "Full name", p.getFullName());
        add(out, "First name", p.getFirstName());
        add(out, "Last name", p.getLastName());
        add(out, "Email", p.getEmail());
        add(out, "Phone", p.getPhone());
        add(out, "City", p.getCity());
        add(out, "Country", p.getCountry());
        add(out, "LinkedIn", p.getLinkedinUrl());
        add(out, "GitHub", p.getGithubUrl());
        add(out, "Portfolio / website", p.getPortfolioUrl());
        add(out, "College / university", p.getSchool());
        add(out, "Degree", p.getDegree());
        add(out, "Branch / discipline", p.getDiscipline());
        add(out, "Graduation year", p.getGradYear());
        add(out, "CGPA", p.getCgpa());
        add(out, "Years of experience", p.getYearsExperience());
        add(out, "Expected salary", p.getExpectedSalary());
        add(out, "Notice period / joining", p.getNoticePeriod());
        add(out, "Cover letter (text)", job.getCoverLetter());
        return out;
    }

    private static void add(List<AnswerSheet.Item> out, String question, String value) {
        if (value != null && !value.isBlank()) {
            out.add(AnswerSheet.Item.of(question, value.strip(), AnswerSheet.Kind.PROFILE, false));
        }
    }

    private static String firstLine(String s) {
        return s == null ? "unknown error" : s.lines().findFirst().orElse("").strip();
    }

    /** Fills the form now and waits until it's done (used by Autopilot). Returns true if it worked. */
    public boolean fillNow(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        job.setApplyState(TaskState.RUNNING);
        job.setApplyMessage("Autopilot is opening the form in Chrome…");
        jobs.save(job);
        try {
            var task = browserThread.submit(() -> run(jobId));
            try {
                task.get(5, java.util.concurrent.TimeUnit.MINUTES);
            } catch (java.util.concurrent.TimeoutException te) {
                task.cancel(true); // not left queued or running: the job would show "running" for good
                jobs.findById(jobId).ifPresent(j -> {
                    j.setApplyState(TaskState.ERROR);
                    j.setApplyMessage("Took longer than 5 minutes, so it was stopped. Try again.");
                    jobs.save(j);
                });
            }
        } catch (Exception e) {
            log.warn("Autopilot auto-fill for job {} failed", jobId, e);
        }
        return jobs.findById(jobId).map(j -> j.getApplyState() == TaskState.DONE).orElse(false);
    }

    public void startInBackground(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        if (job.getApplyState() == TaskState.RUNNING) {
            return;
        }
        job.setApplyState(TaskState.RUNNING);
        job.setApplyMessage("Opening the form in Chrome…");
        jobs.save(job);
        browserThread.submit(() -> run(jobId));
    }

    private void run(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        Profile profile = profiles.get();
        try {
            Page page = browser().newContext(new Browser.NewContextOptions().setViewportSize(null)).newPage();
            page.navigate(applyUrl(job));
            page.waitForLoadState();
            page.waitForTimeout(2000); // let React-based forms render
            if ("workable".equals(job.getSource())) {
                openWorkableForm(page);
            }


            Path resume = pdfs.file(job, PdfService.RESUME);
            if (resume == null) {
                resume = profiles.originalResumePdf();
            }
            var result = new FormFiller(page, profile, job, (question, kind) -> aiAnswer(question, kind, job, profile)).fill(
                    resume == null ? null : new FormFiller.Upload(resume, PdfService.niceName(profile, job, "Resume")),
                    pdfs.file(job, PdfService.COVER_LETTER) == null ? null
                            : new FormFiller.Upload(pdfs.file(job, PdfService.COVER_LETTER),
                                    PdfService.niceName(profile, job, "Cover Letter")),
                    job.getCoverLetter());
            page.bringToFront();

            StringBuilder msg = new StringBuilder();
            msg.append(result.filled().isEmpty()
                    ? "Opened the form but could not recognise any fields. Fill it in yourself in the Chrome window."
                    : "Filled: " + String.join(", ", result.filled()) + ".");
            if (!result.aiWritten().isEmpty()) {
                msg.append(" Written by the local AI, read these first: ").append(String.join(" · ", result.aiWritten())).append(".");
            }
            if (!result.legal().isEmpty()) {
                msg.append(" Agreements for you to read and accept yourself: ").append(String.join(" · ", result.legal())).append(".");
            }
            if (!result.needsYou().isEmpty()) {
                msg.append(" Still needs you: ").append(String.join(" · ", result.needsYou())).append(".");
                boolean onlyForYou = result.needsYou().stream().allMatch(n -> n.equals(FormFiller.CAPTCHA)
                        || n.startsWith("Experience and Education") || n.startsWith("the phone country code")
                        || n.startsWith("the questions after Next"));
                if (!onlyForYou) {
                    msg.append(" Add the answers on the Profile tab (Application answers) and Auto-fill can do them next time.");
                }
            }
            msg.append(" Check everything in the Chrome window, press Submit there, then click \"I submitted it\".");
            job.setApplyState(TaskState.DONE);
            job.setApplyMessage(cut(msg.toString(), 4000));
        } catch (Exception e) {
            log.warn("Auto-fill for job {} failed", jobId, e);
            job.setApplyState(TaskState.ERROR);
            job.setApplyMessage(cut("Could not fill the form: " + e.getMessage(), 4000));
        }
        jobs.save(job);
    }

    /** "Why do you want to join us?", "Tell us about yourself", "Cover letter"… */
    private static final java.util.regex.Pattern WHY_YOU = java.util.regex.Pattern.compile(
            "(?i)why (do you want|are you interested|would you like|us\\b|this (role|company|position)|should we|join)|cover letter|"
            + "tell us (about yourself|why)|about yourself|motivation|what interests you|why are you a (good )?fit|"
            + "note to the hiring|anything else (you'd like|we should)|additional information|introduce yourself|summary of (your )?profile");

    /**
     * Instant answer from this job's tailored cover letter / summary (no AI wait), for the common open questions.
     * Null when the question isn't one of those.
     */
    static String fromLetter(String question, String kind, Job job) {
        if (question == null || !WHY_YOU.matcher(question).find()) {
            return null;
        }
        String letter = nz(job.getCoverLetter());
        java.util.List<String> paras = java.util.Arrays.stream(letter.split("\\n\\s*\\n")).map(String::strip)
                .filter(x -> !x.isEmpty() && !x.startsWith("Dear ") && !x.startsWith("Best regards")).toList();
        if (paras.isEmpty()) {
            return nz(job.getTailoredSummary()).isBlank() ? null : job.getTailoredSummary().strip();
        }
        if (question.toLowerCase(java.util.Locale.ROOT).contains("cover letter")) {
            return letter.strip();
        }
        // the opening (role, who you are, the skills it asks for) and the best-matching entry
        String answer = paras.get(0) + (paras.size() > 1 && "textarea".equals(kind) ? " " + paras.get(1) : "");
        return answer.length() > 1500 ? answer.substring(0, 1500) : answer;
    }

    /** Short first-person answer to an open question, from the resume only. Null if the AI can't answer honestly. */
    private String aiAnswer(String question, String kind, Job job, Profile p) {
        String quick = fromLetter(question, kind, job);
        if (quick != null) {
            return quick;
        }
        try {
            // at most a minute: a form must not wait for minutes on one question (it goes to your Profile page instead)
            String answer = ollama.generateQuick(p, """
                    JOB: %s at %s
                    JOB DESCRIPTION (start):
                    %s

                    CANDIDATE: %s
                    RESUME:
                    %s

                    The application form asks: "%s"
                    Answer it for the candidate in the first person, in %s, using ONLY facts from the resume.
                    Never invent employers, numbers, dates, grades, ratings or skills. Plain, natural English.
                    If the resume does not contain what is needed to answer truthfully, reply with exactly: SKIP
                    Reply with the answer text only.
                    """.formatted(job.getTitle(), job.getCompany(), cut(nz(job.getDescription()), 2500), p.getFullName(),
                    cut(nz(p.getResumeText()), 6000), question,
                    kind.equals("textarea") ? "2 to 4 sentences (max 90 words)" : "one short sentence"), 200).strip();
            answer = answer.replaceFirst("(?is)^\\s*(here(?:'s| is)[^\\n]*?:)\\s*", "").replaceAll("^\"|\"$", "").strip();
            return answer.isEmpty() || answer.toUpperCase(java.util.Locale.ROOT).startsWith("SKIP") ? null : answer;
        } catch (RuntimeException e) {
            log.debug("AI answer failed for {}", question, e);
            return null;
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private Browser browser() {
        if (browser != null && browser.isConnected()) {
            return browser;
        }
        var options = new BrowserType.LaunchOptions().setHeadless(headless);
        if (chromeInstalled()) {
            options.setChannel("chrome");
        }
        if (!headless) {
            options.setArgs(List.of("--start-maximized"));
        }
        browser = playwright().chromium().launch(options);
        return browser;
    }

    private Browser reader() {
        if (reader != null && reader.isConnected()) {
            return reader;
        }
        var options = new BrowserType.LaunchOptions().setHeadless(true);
        if (chromeInstalled()) {
            options.setChannel("chrome");
        }
        reader = playwright().chromium().launch(options);
        return reader;
    }

    private Playwright playwright() {
        if (playwright == null) {
            // With Chrome installed, use it and skip Playwright's own browser download (~150 MB)
            playwright = chromeInstalled()
                    ? Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))
                    : Playwright.create();
        }
        return playwright;
    }

    private static String cut(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    @PreDestroy
    void shutdown() {
        browserThread.submit(() -> {
            if (playwright != null) {
                playwright.close();
            }
        });
        browserThread.shutdown();
    }
}
