package com.jobpilot.web;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.server.ResponseStatusException;

import com.jobpilot.apply.AnswerSheet;
import com.jobpilot.apply.ApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.job.TaskState;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.tailor.PdfService;

/**
 * The small local API the JobPilot Chrome extension uses to fill a form you have open in your own browser.
 * Every call needs the extension's header, so ordinary web pages can't read your details from it
 * (a custom header makes the browser ask first, and JobPilot never says yes to other sites).
 */
@Controller
public class ExtensionController {

    static final String HEADER = "X-JobPilot";

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final ApplyService apply;
    private final PdfService pdfs;
    private final com.jobpilot.source.ManatalSource manatal;
    private final com.jobpilot.apply.LinkApplyService links;
    private final com.jobpilot.source.CompanyDiscovery discovery;
    private final com.jobpilot.search.BoardSearch boards;
    private final com.jobpilot.search.JobSearchService search;

    /** The job whose form you opened last from JobPilot, so the extension knows which job a page belongs to. */
    private volatile Long lastOpened;
    private volatile Instant lastOpenedAt = Instant.EPOCH;

    public ExtensionController(JobRepository jobs, ProfileService profiles, ApplyService apply, PdfService pdfs,
            com.jobpilot.apply.LinkApplyService links, com.jobpilot.source.ManatalSource manatal,
            com.jobpilot.source.CompanyDiscovery discovery, com.jobpilot.search.BoardSearch boards,
            com.jobpilot.search.JobSearchService search) {
        this.boards = boards;
        this.search = search;
        this.discovery = discovery;
        this.manatal = manatal;
        this.jobs = jobs;
        this.profiles = profiles;
        this.apply = apply;
        this.pdfs = pdfs;
        this.links = links;
        links.onReady(this::queue);
    }

    /**
     * The queue lives in memory: after a restart, jobs queued in the last 2 days that never got a result (applied,
     * skipped, needs login, questions) are put back, instead of staying "tried" without ever being opened.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    public void restoreQueue() {
        if (isStopped()) {
            return;
        }
        Instant since = Instant.now().minus(java.time.Duration.ofDays(30));
        List<Long> lost = java.util.stream.Stream.of(com.jobpilot.job.JobStatus.TAILORED, com.jobpilot.job.JobStatus.SHORTLISTED)
                .flatMap(st -> jobs.findByStatusOrderByScoreDescFoundAtDesc(st).stream())
                .filter(j -> j.getExtensionTriedAt() != null && j.getExtensionTriedAt().isAfter(since))
                .filter(j -> j.getApplyMessage() == null || j.getApplyMessage().isBlank())
                .map(com.jobpilot.job.Job::getId).toList();
        if (!lost.isEmpty()) {
            pendingRun.set(new RunRequest(0, lost));
            org.slf4j.LoggerFactory.getLogger(ExtensionController.class).info("Put {} unfinished jobs back in the apply queue", lost.size());
        }
    }

    /** "Stop all" is remembered in this file, so a restart doesn't start applying again. */
    private static final java.nio.file.Path STOP_FILE = java.nio.file.Path.of("data", "stopped");

    public boolean isStopped() {
        return Files.exists(STOP_FILE);
    }

    /** Stops everything: the waiting queue is emptied and the extension closes its tabs, until you resume. */
    public void stopAll() {
        try {
            Files.createDirectories(STOP_FILE.getParent());
            Files.writeString(STOP_FILE, Instant.now().toString());
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        pendingRun.set(new RunRequest(0, List.of()));
    }

    /** Carries on: the jobs that were queued but never finished go back in the queue. */
    public void resume() {
        try {
            Files.deleteIfExists(STOP_FILE);
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        restoreQueue();
    }

    @GetMapping("/api/ext/stop")
    @ResponseBody
    public Map<String, Boolean> stopState(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        return Map.of("stop", isStopped());
    }

    @PostMapping("/api/ext/stop")
    @ResponseBody
    public Map<String, Boolean> stopFromExtension(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        stopAll();
        return Map.of("stop", true);
    }

    /** One job you chose: goes to the front of the queue, so the extension opens it next. */
    public void queueFirst(Long id) {
        try {
            Files.deleteIfExists(STOP_FILE); // you asked for this job: that ends a stop
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        jobs.findById(id).ifPresent(j -> {
            j.setExtensionTriedAt(Instant.now());
            jobs.save(j);
        });
        pendingRun.updateAndGet(r -> {
            List<Long> all = new java.util.ArrayList<>();
            all.add(id);
            r.ids().stream().filter(x -> !x.equals(id)).forEach(all::add);
            return new RunRequest(r.count(), all);
        });
    }

    /** Adds jobs to the run the extension picks up next (keeping any already waiting). */
    public void queue(List<Long> ids) {
        for (Long id : ids) { // remembered, so the auto-sender doesn't send it again
            jobs.findById(id).ifPresent(j -> {
                j.setExtensionTriedAt(Instant.now());
                jobs.save(j);
            });
        }
        pendingRun.updateAndGet(r -> {
            List<Long> all = new java.util.ArrayList<>(r.ids());
            ids.stream().filter(id -> !all.contains(id)).forEach(all::add);
            return new RunRequest(r.count(), all); // no cap here: the extension collects 60 at a time
        });
    }

    /** "Open the form" goes through here: remembers the job, then opens its application page. */
    @GetMapping("/jobs/{id}/open")
    public String open(@PathVariable Long id) {
        Job job = find(id);
        lastOpened = id;
        lastOpenedAt = Instant.now();
        return "redirect:" + ApplyService.applyUrl(job);
    }

    public record JobInfo(long id, String title, String company, String location, String applyUrl, boolean hasResume,
            boolean chosenByYou, boolean paidEnoughThere) {
    }

    /** skipPlaces: the places on your Profile that the extension should skip too. */
    public record Lookup(JobInfo match, boolean exact, List<JobInfo> jobs, boolean hasPhoto, List<String> skipPlaces) {
    }

    /** Which job the page at {@code url} belongs to (if JobPilot can tell), plus every job ready to apply to. */
    @GetMapping("/api/ext/jobs")
    @ResponseBody
    public Lookup lookup(@RequestHeader(value = HEADER, required = false) String header,
            @RequestParam(defaultValue = "") String url) {
        check(header);
        List<Job> ready = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.SHORTLISTED, JobStatus.TAILORED))
                .stream().filter(j -> j.getTailorState() != TaskState.RUNNING) // untailored jobs go with your original resume
                .filter(j -> !alreadyApplied(j, applied()))
                .filter(j -> !profiles.get().tooOld(j.getPostedAt()))
                .filter(j -> "link".equals(j.getSource())
                        || com.jobpilot.search.JobMatcher.experienceFit(j.getTitle(), j.getDescription(), profiles.get()) != null)
                .sorted(java.util.Comparator.comparingInt(Job::getScore).reversed()).toList();
        Job match = ready.stream().filter(j -> samePage(url, ApplyService.applyUrl(j)) || samePage(url, j.getUrl()))
                .findFirst().orElse(null);
        if (match == null) { // a job waiting in Needs you: "Do this tab" on its page fills it
            match = jobs.findByStatusOrderByScoreDescFoundAtDesc(JobStatus.NEEDS_YOU).stream()
                    .filter(j -> samePage(url, ApplyService.applyUrl(j)) || samePage(url, j.getUrl())).findFirst().orElse(null);
        }
        boolean exact = match != null;
        if (match == null && lastOpened != null && Duration.between(lastOpenedAt, Instant.now()).toHours() < 3) {
            match = jobs.findById(lastOpened).orElse(null);
        }
        return new Lookup(match == null ? null : info(match), exact, ready.stream().map(this::info).toList(), profiles.photo() != null,
                Profile.lines(profiles.get().getSkipLocations()));
    }

    public record AnswersRequest(List<ApplyService.FormField> fields, boolean useAi) {
    }

    /** Answers for the questions the extension read from the form, in the same order. */
    @PostMapping("/api/ext/jobs/{id}/answers")
    @ResponseBody
    public List<AnswerSheet.Item> answers(@RequestHeader(value = HEADER, required = false) String header,
            @PathVariable Long id, @RequestBody AnswersRequest request) {
        check(header);
        List<ApplyService.FormField> fields = request.fields() == null ? List.of() : request.fields();
        if (fields.size() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many fields");
        }
        return apply.answerFields(find(id), fields, request.useAi());
    }

    /** This job's tailored resume (or your original one), cover letter, or your photo, for the extension to attach. */
    @GetMapping("/api/ext/jobs/{id}/files/{kind}")
    public ResponseEntity<byte[]> file(@RequestHeader(value = HEADER, required = false) String header,
            @PathVariable Long id, @PathVariable String kind) throws IOException {
        check(header);
        Job job = find(id);
        Profile p = profiles.get();
        Path path;
        String name;
        MediaType type = MediaType.APPLICATION_PDF;
        switch (kind) {
            case "resume" -> {
                path = pdfs.file(job, PdfService.RESUME);
                if (path == null) {
                    path = profiles.originalResumePdf();
                }
                name = PdfService.niceName(p, job, "Resume");
            }
            case "cover-letter" -> {
                path = pdfs.file(job, PdfService.COVER_LETTER);
                name = PdfService.niceName(p, job, "Cover Letter");
            }
            case "photo" -> {
                path = profiles.photo();
                boolean png = path != null && path.toString().endsWith(".png");
                type = png ? MediaType.IMAGE_PNG : MediaType.IMAGE_JPEG;
                name = (p.getFullName().isBlank() ? "Photo" : p.getFullName().replaceAll("[^A-Za-z0-9]+", "-") + "-Photo")
                        + (png ? ".png" : ".jpg");
            }
            default -> throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        if (path == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        return ResponseEntity.ok().contentType(type)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(Files.readAllBytes(path));
    }

    /** A run you asked for (from here or the command line) that the extension hasn't picked up yet. */
    private final java.util.concurrent.atomic.AtomicReference<RunRequest> pendingRun = new java.util.concurrent.atomic.AtomicReference<>(new RunRequest(0, List.of()));
    /** The extension's progress lines, newest last, so you can follow a run without opening Chrome. */
    private final java.util.Deque<String> runLog = new java.util.concurrent.ConcurrentLinkedDeque<>();

    /** {@code count} best jobs, or exactly the jobs in {@code ids} when given. */
    public record RunRequest(int count, List<Long> ids) {
    }

    /** Asks the extension to apply to {@code count} jobs; it checks every half minute. */
    @PostMapping("/api/ext/run-request")
    @ResponseBody
    public RunRequest requestRun(@RequestHeader(value = HEADER, required = false) String header, @RequestBody RunRequest request) {
        check(header);
        List<Long> ids = request.ids() == null ? List.of() : request.ids().stream().limit(60).toList();
        pendingRun.set(new RunRequest(Math.max(0, Math.min(60, request.count())), ids));
        return pendingRun.get();
    }

    /** True when no jobs are waiting for the extension to collect. */
    public boolean nothingWaiting() {
        RunRequest r = pendingRun.get();
        return r.count() == 0 && r.ids().isEmpty();
    }

    /** The extension collects the waiting run (once). */
    @GetMapping("/api/ext/run-request")
    @ResponseBody
    public RunRequest takeRun(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        if (isStopped()) {
            return new RunRequest(0, List.of());
        }
        // at most 60 per run: the rest stay waiting for the next collection instead of being dropped
        RunRequest[] taken = new RunRequest[1];
        pendingRun.updateAndGet(r -> {
            taken[0] = new RunRequest(r.count(), r.ids().stream().limit(60).toList());
            return new RunRequest(0, r.ids().stream().skip(60).toList());
        });
        return taken[0];
    }

    public record LogLine(String line) {
    }

    @PostMapping("/api/ext/log")
    @ResponseBody
    public Map<String, String> addLog(@RequestHeader(value = HEADER, required = false) String header, @RequestBody LogLine line) {
        check(header);
        if (line.line() != null) {
            SignInNotice.seen(line.line().strip());
            runLog.addLast(java.time.LocalTime.now().withNano(0) + " " + line.line().strip().substring(0, Math.min(400, line.line().strip().length())));
            while (runLog.size() > 300) {
                runLog.pollFirst();
            }
        }
        return Map.of("ok", "yes");
    }

    @GetMapping(value = "/api/ext/log", produces = MediaType.TEXT_PLAIN_VALUE)
    @ResponseBody
    public String readLog(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        return String.join("\n", runLog) + "\n";
    }

    public record Shot(String name, String url, List<String> buttons, String data) {
    }

    /** A screenshot of a tab the extension got stuck on, kept in data/ext-shots for looking at later. */
    @PostMapping("/api/ext/shot")
    @ResponseBody
    public Map<String, String> shot(@RequestHeader(value = HEADER, required = false) String header, @RequestBody Shot shot) throws IOException {
        check(header);
        Path dir = Path.of("data", "ext-shots");
        Files.createDirectories(dir);
        String base = java.time.LocalDateTime.now().withNano(0).toString().replace(':', '-') + "-"
                + String.valueOf(shot.name()).replaceAll("[^A-Za-z0-9]+", "-");
        String data = shot.data() == null ? "" : shot.data().replaceFirst("^data:image/\\w+;base64,", "");
        if (!data.isEmpty() && data.length() < 8_000_000) {
            Files.write(dir.resolve(base + ".jpg"), java.util.Base64.getDecoder().decode(data));
        }
        Files.writeString(dir.resolve(base + ".txt"), shot.url() + "\n" + String.join("\n", shot.buttons() == null ? List.of() : shot.buttons()));
        return Map.of("ok", "yes");
    }

    public record SkipRequest(String reason) {
    }

    /** The job's own page shows it's somewhere you skip: marks it Skipped so it doesn't come back. */
    /** Chrome couldn't finish a form without you (robot check, sign-in, no form): noted, so it isn't queued again and again. */
    @PostMapping("/api/ext/jobs/{id}/gave-up")
    @ResponseBody
    public Map<String, String> gaveUp(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id) {
        check(header);
        Job job = find(id);
        if (job.getApplyMessage() == null || job.getApplyMessage().isBlank()) {
            job.setApplyMessage("Chrome couldn't finish this form without you (robot check, sign-in or no form). Open it to apply yourself.");
            parkForYou(job);
            jobs.save(job);
        }
        return Map.of("status", job.getStatus().name());
    }

    /** A form only you can finish moves to Needs you, with the reason kept: open it and apply yourself. */
    private static void parkForYou(Job job) {
        if (job.getStatus() == JobStatus.TAILORED || job.getStatus() == JobStatus.SHORTLISTED || job.getStatus() == JobStatus.FOUND) {
            job.setStatus(JobStatus.NEEDS_YOU);
            job.setStatusChangedAt(Instant.now());
        }
    }

    @PostMapping("/api/ext/jobs/{id}/skip")
    @ResponseBody
    public Map<String, String> skip(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) SkipRequest request) {
        check(header);
        Job job = find(id);
        if (job.getStatus() != JobStatus.APPLIED) {
            String why = request == null || request.reason() == null ? "" : request.reason();
            // only a closed job is Skipped; one in a place you skip is simply not a fit
            job.setStatus(why.toLowerCase(java.util.Locale.ROOT).contains("closed") ? JobStatus.SKIPPED : JobStatus.NOT_FIT);
            job.setStatusChangedAt(Instant.now());
            job.setApplyMessage("Skipped by the extension: " + (request == null || request.reason() == null ? "" : request.reason()));
            jobs.save(job);
        }
        return Map.of("status", job.getStatus().name());
    }

    /** What the site showed after Submit, kept as proof that the application went through. */
    public record Confirmation(String evidence, String url) {
    }

    static String appliedMessage(java.time.LocalDateTime at, Confirmation c) {
        String said = c.evidence().replaceAll("\\s+", " ").strip();
        if (said.length() > 300) {
            said = said.substring(0, 300) + "…";
        }
        return "Submitted by the extension on " + at.toLocalDate() + " at " + at.toLocalTime().withSecond(0).withNano(0)
                + ". The site said: \"" + said + "\"" + (c.url() == null || c.url().isBlank() ? "" : " (" + c.url() + ")")
                + ". A screenshot is in data/ext-shots.";
    }

    public record PostingAge(Integer days, boolean tooOld) {
    }

    /**
     * How old the Manatal posting at {@code url} really is (estimated from its job number), for jobs that a job board
     * dated by when it re-listed them. Marks the job Skipped when it's older than your limit.
     */
    @GetMapping("/api/ext/jobs/{id}/posting-age")
    @ResponseBody
    public PostingAge postingAge(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestParam String url) {
        check(header);
        Job job = find(id);
        java.time.Instant posted = manatal.postedAt(url, job.getTitle());
        if (posted == null) {
            return new PostingAge(null, false);
        }
        int days = (int) java.time.Duration.between(posted, Instant.now()).toDays();
        Profile p = profiles.get();
        boolean old = p.tooOld(posted);
        if (old && job.getStatus() != JobStatus.APPLIED) {
            job.setPostedAt(posted);
            job.setStatus(JobStatus.NOT_FIT);
            job.setStatusChangedAt(Instant.now());
            job.setApplyMessage("Skipped: the company's Manatal posting is about " + days + " days old.");
            jobs.save(job);
        }
        return new PostingAge(days, old);
    }

    public record PageRequest(String url, String title, String text) {
    }

    /** "Do this tab" on a page JobPilot doesn't know: saves it as a job so its questions can be answered. */
    @PostMapping("/api/ext/jobs/from-page")
    @ResponseBody
    public JobInfo fromPage(@RequestHeader(value = HEADER, required = false) String header, @RequestBody PageRequest page) {
        check(header);
        if (page.url() == null || !page.url().matches("https?://.+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a web page");
        }
        String text = page.text() == null ? "" : page.text();
        return info(links.fromBrowser(page.url(), page.title(), text.length() > 20_000 ? text.substring(0, 20_000) : text));
    }

    public record LinksRequest(String text) {
    }

    /** Links pasted in the extension's popup: read, tailored, then filled and submitted (like the Apply page's box). */
    @PostMapping("/api/ext/links")
    @ResponseBody
    public Map<String, Object> addLinks(@RequestHeader(value = HEADER, required = false) String header, @RequestBody LinksRequest req) {
        check(header);
        var added = links.add(req.text());
        return Map.of("added", added.jobs().size(), "problems", added.problems());
    }

    public record DiscoverRequest(String url) {
    }

    /** The extension reached a company's form (often via a job board): that company's other jobs get searched too. */
    @PostMapping("/api/ext/discover")
    @ResponseBody
    public Map<String, Object> discover(@RequestHeader(value = HEADER, required = false) String header, @RequestBody DiscoverRequest req) {
        check(header);
        return Map.of("added", discovery.learn(req.url()).stream().map(f -> f.board() + ":" + f.company()).toList());
    }

    // ---- job sites read in your own Chrome (LinkedIn, Naukri, Wellfound) ---------------------------------------

    public record BoardPlan(List<com.jobpilot.search.BoardSearch.Search> searches, int pagesPerSite) {
    }

    /** The search pages the extension should read now (empty when it isn't time). */
    @GetMapping("/api/ext/boards/plan")
    @ResponseBody
    public BoardPlan boardPlan(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        if (isStopped()) {
            return new BoardPlan(List.of(), com.jobpilot.search.BoardSearch.PAGES_PER_SITE);
        }
        return new BoardPlan(boards.due(profiles.get()), com.jobpilot.search.BoardSearch.PAGES_PER_SITE);
    }

    private static String companyOf(String url) {
        String c = com.jobpilot.apply.LinkApplyService.companyFromAddress(url);
        return c == null || c.isBlank() ? "Unknown company" : c;
    }

    /** Read the job sites on the extension's next check (the Search button does this too). */
    @PostMapping("/api/ext/boards/now")
    @ResponseBody
    public Map<String, String> boardsNow(@RequestHeader(value = HEADER, required = false) String header) {
        check(header);
        boards.want();
        return Map.of("ok", "yes");
    }

    public record BoardRef(String board, String id, String title) {
    }

    /** Of the jobs on a results page, the ones JobPilot hasn't seen (so known ones aren't opened again). */
    @PostMapping("/api/ext/boards/unknown")
    @ResponseBody
    public List<String> boardUnknown(@RequestHeader(value = HEADER, required = false) String header, @RequestBody List<BoardRef> refs) {
        check(header);
        var profile = profiles.get();
        // only jobs not seen before, and (when the list shows a title) only titles that could fit you: opening each
        // job page is the slow part of reading a job site
        return refs.stream().filter(r -> r.id() != null && jobs.findByExternalKey(r.board() + ":" + r.id()).isEmpty())
                .filter(r -> r.title() == null || r.title().isBlank() || com.jobpilot.search.JobMatcher.worthOpening(r.title(), profile))
                .map(BoardRef::id).distinct().toList();
    }

    public record BoardJob(String board, String id, String url, String title, String company, String location, String text,
            Integer postedDays) {
    }

    /** Jobs the extension read on a job site: checked like every other job; good ones are tailored and applied to. */
    @PostMapping("/api/ext/boards/jobs")
    @ResponseBody
    public Map<String, Object> boardJobs(@RequestHeader(value = HEADER, required = false) String header, @RequestBody List<BoardJob> found) {
        check(header);
        List<com.jobpilot.source.JobPosting> postings = found.stream()
                .filter(b -> b.id() != null && b.title() != null && b.url() != null && b.url().matches("https://[^ ]+"))
                .map(b -> new com.jobpilot.source.JobPosting(b.board(), b.id(), b.board(),
                        b.company() == null || b.company().isBlank() ? companyOf(b.url()) : b.company().strip(), b.title().strip(),
                        b.location(), b.url(), b.text() == null ? "" : b.text().length() > 20_000 ? b.text().substring(0, 20_000) : b.text(),
                        b.postedDays() == null ? null : Instant.now().minus(java.time.Duration.ofDays(b.postedDays()))))
                .toList();
        List<Long> good = search.addFromBrowser(postings, profiles.get().getAutoMinScore());
        links.tailorAndSend(good);
        return Map.of("read", postings.size(), "applying", good.size());
    }

    public record NeedsLogin(String url) {
    }

    /** The extension reached a sign-in / sign-up page for this job: noted on the job so you know where to sign in. */
    public record Questions(List<String> questions) { }

    /** A form stopped at questions only you can answer: list them on the Profile page, retry the job once answered. */
    @PostMapping("/api/ext/jobs/{id}/questions")
    @ResponseBody
    public Map<String, String> questions(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody Questions req) {
        check(header);
        Job job = find(id);
        if (req.questions() != null && !req.questions().isEmpty()) {
            profiles.addOpenQuestions(req.questions());
            job.setWaitingAnswers(true);
            jobs.save(job);
        }
        return Map.of("ok", "true");
    }

    @PostMapping("/api/ext/jobs/{id}/needs-login")
    @ResponseBody
    public Map<String, String> needsLogin(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) NeedsLogin req) {
        check(header);
        Job job = find(id);
        String host = "";
        try {
            host = URI.create(req == null || req.url() == null ? "" : req.url()).getHost();
        } catch (Exception e) {
            // keep it blank
        }
        job.setApplyMessage("Needs your account" + (host == null || host.isBlank() ? "" : " on " + host)
                + ": sign in (or sign up) there, then press Do this tab. The tab was left open.");
        parkForYou(job);
        jobs.save(job);
        return Map.of("ok", "yes");
    }

    /** You submitted the form: marks the job Applied. */
    @PostMapping("/api/ext/jobs/{id}/applied")
    @ResponseBody
    public Map<String, String> applied(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) Confirmation confirmation) {
        check(header);
        Job job = find(id);
        job.setStatus(JobStatus.APPLIED);
        job.setStatusChangedAt(Instant.now());
        job.setApplyMessage(confirmation == null || confirmation.evidence() == null
                ? "Marked as applied on " + java.time.LocalDate.now() + " (from the extension)."
                : appliedMessage(java.time.LocalDateTime.now(), confirmation));
        jobs.save(job);
        return Map.of("status", "APPLIED");
    }

    /** "AIDA|full stack java engineer" for jobs you already applied to: the same posting can come from two sources. */
    private java.util.Set<String> applied() {
        return jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED)).stream()
                .map(ExtensionController::sameJobKey).collect(java.util.stream.Collectors.toSet());
    }

    private static boolean alreadyApplied(Job j, java.util.Set<String> applied) {
        return applied.contains(sameJobKey(j));
    }

    /** Company's first word and the title without "(Remote)"-style notes, so one posting seen twice matches. */
    static String sameJobKey(Job j) {
        String company = j.getCompany() == null ? "" : j.getCompany().strip().toLowerCase(java.util.Locale.ROOT).split("\\s+")[0];
        // the title's words in order, without filler ("Dev", "Developer", "Remote"): ".Net + Angular (Full Stack)" and
        // ".net + Angular (Full stack Dev)" are the same posting; "Java Developer (CouchBase)" and "Java Developer" are not
        String title = j.getTitle() == null ? "" : java.util.Arrays.stream(j.getTitle().toLowerCase(java.util.Locale.ROOT)
                .split("[^a-z0-9]+"))
                .filter(w -> !w.isEmpty() && !java.util.Set.of("developer", "dev", "engineer", "remote", "india", "sr", "jr", "the", "and").contains(w))
                .distinct().sorted().collect(java.util.stream.Collectors.joining(" "));
        return company + "|" + title;
    }

    private JobInfo info(Job j) {
        return new JobInfo(j.getId(), j.getTitle(), j.getCompany(), j.getLocation(), ApplyService.applyUrl(j),
                pdfs.file(j, PdfService.RESUME) != null, "link".equals(j.getSource()),
                com.jobpilot.search.JobMatcher.paidEnoughThere(j.getLocation(), j.getTitle() + "\n" + j.getDescription(), profiles.get()));
    }

    /** Same host and path, ignoring query strings and a trailing "/apply". */
    static boolean samePage(String a, String b) {
        if (a == null || b == null || a.isBlank() || b.isBlank()) {
            return false;
        }
        try {
            URI x = URI.create(a.strip());
            URI y = URI.create(b.strip());
            return x.getHost() != null && x.getHost().equalsIgnoreCase(y.getHost()) && path(x).equals(path(y));
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static String path(URI u) {
        String p = u.getPath() == null ? "" : u.getPath().replaceAll("/+$", "");
        return p.replaceAll("/(apply|application)$", "");
    }

    private static void check(String header) {
        if (!"extension".equals(header)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the JobPilot extension may call this");
        }
    }

    private Job find(Long id) {
        return jobs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }
}
