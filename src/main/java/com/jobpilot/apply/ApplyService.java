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
 * Opens a job's application form in a real Chrome window and fills it in.
 * The window stays open so you can check everything, answer custom questions and press Submit yourself.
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

    /** The page with the actual form for this job. */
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

    /** Sites whose application forms Auto-fill knows how to open and fill. */
    public static final java.util.Set<String> AUTO_FILL_SOURCES =
            java.util.Set.of("greenhouse", "lever", "ashby", "workable", "keka", "smartrecruiters");

    public static boolean canAutoFill(Job job) {
        return job != null && AUTO_FILL_SOURCES.contains(job.getSource());
    }

    /**
     * True while the page shows a bot check (SmartRecruiters uses one). JobPilot never solves these:
     * you complete it in the Chrome window and Auto-fill carries on.
     */
    static boolean humanCheckShown(Page page) {
        try {
            return page.frames().stream().anyMatch(f -> f.url().contains("captcha-delivery.com"));
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Sites Autopilot fills by itself. SmartRecruiters asks for a human check first, so you start those yourself. */
    public static boolean autopilotCanFill(Job job) {
        return canAutoFill(job) && !"smartrecruiters".equals(job.getSource());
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
        if ("keka".equals(job.getSource()) && job.getUrl() != null) {
            return job.getUrl().replace("/careers/jobdetails/", "/careers/applyjob/");
        }
        if ("smartrecruiters".equals(job.getSource()) && job.getBoard() != null) {
            return "https://jobs.smartrecruiters.com/oneclick-ui/company/" + job.getBoard() + "/publication/" + id
                    + "?dcr_ci=" + job.getBoard();
        }
        return job.getUrl();
    }

    /** Fills the form now and waits until it's done (used by Autopilot). Returns true if it worked. */
    public boolean fillNow(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        job.setApplyState(TaskState.RUNNING);
        job.setApplyMessage("Autopilot is opening the form in Chrome…");
        jobs.save(job);
        try {
            browserThread.submit(() -> run(jobId)).get(5, java.util.concurrent.TimeUnit.MINUTES);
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
            if (humanCheckShown(page)) {
                job.setApplyMessage("The site wants a quick human check first. Complete it in the Chrome window and the form "
                        + "fills itself (waiting up to 5 minutes).");
                jobs.save(job);
                page.bringToFront();
                for (int i = 0; i < 100 && humanCheckShown(page); i++) {
                    page.waitForTimeout(3000);
                }
                if (humanCheckShown(page)) {
                    throw new IllegalStateException("The human check in the Chrome window wasn't completed. Press Auto-fill again "
                            + "and complete it there.");
                }
                page.waitForTimeout(3000); // the form loads after the check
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

    /** Short first-person answer to an open question, from the resume only. Null if the AI can't answer honestly. */
    private String aiAnswer(String question, String kind, Job job, Profile p) {
        try {
            String answer = ollama.generate(p, """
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
        if (playwright == null) {
            // With Chrome installed, use it and skip Playwright's own browser download (~150 MB)
            playwright = chromeInstalled()
                    ? Playwright.create(new Playwright.CreateOptions().setEnv(Map.of("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")))
                    : Playwright.create();
        }
        var options = new BrowserType.LaunchOptions().setHeadless(headless);
        if (chromeInstalled()) {
            options.setChannel("chrome");
        }
        if (!headless) {
            options.setArgs(List.of("--start-maximized"));
        }
        browser = playwright.chromium().launch(options);
        return browser;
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
