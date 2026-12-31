package com.jobpilot.web.ext;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import com.jobpilot.apply.AnswerSheet;
import com.jobpilot.apply.ApplyService;
import com.jobpilot.apply.LinkApplyService;
import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.job.TaskState;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.JobMatcher;
import com.jobpilot.source.CompanyDiscovery;
import com.jobpilot.source.ManatalSource;
import com.jobpilot.tailor.PdfService;

/** Job lookup, answers and files for the extension, plus saving pages and links it sends in. */
@Service
public class ExtensionJobService {

    public record JobInfo(long id, String title, String company, String location, String applyUrl, boolean hasResume,
            boolean chosenByYou, boolean paidEnoughThere) {
    }

    /** skipPlaces: the places on your Profile that the extension should skip too. */
    public record Lookup(JobInfo match, boolean exact, List<JobInfo> jobs, boolean hasPhoto, List<String> skipPlaces) {
    }

    public record PostingAge(Integer days, boolean tooOld) {
    }

    /** A file for the extension to attach: the bytes, the name the recruiter will see and its media type. */
    public record Download(byte[] bytes, String name, MediaType type) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final ApplyService apply;
    private final PdfService pdfs;
    private final ManatalSource manatal;
    private final LinkApplyService links;
    private final CompanyDiscovery discovery;

    /** The job whose form you opened last from JobPilot, so the extension knows which job a page belongs to. */
    private volatile Long lastOpened;
    private volatile Instant lastOpenedAt = Instant.EPOCH;

    public ExtensionJobService(JobRepository jobs, ProfileService profiles, ApplyService apply, PdfService pdfs,
            ManatalSource manatal, LinkApplyService links, CompanyDiscovery discovery) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.apply = apply;
        this.pdfs = pdfs;
        this.manatal = manatal;
        this.links = links;
        this.discovery = discovery;
    }

    public Job find(Long id) {
        return jobs.findById(id).orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    /** "Open the form" goes through here: remembers the job and returns its application page. */
    public String open(Long id) {
        Job job = find(id);
        lastOpened = id;
        lastOpenedAt = Instant.now();
        return ApplyService.applyUrl(job);
    }

    /** Which job the page at {@code url} belongs to (if JobPilot can tell), plus every job ready to apply to. */
    public Lookup lookup(String url) {
        Set<String> applied = applied(); // once, not once per job
        List<Job> ready = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.SHORTLISTED, JobStatus.TAILORED))
                .stream().filter(j -> j.getTailorState() != TaskState.RUNNING) // untailored jobs go with your original resume
                .filter(j -> !alreadyApplied(j, applied))
                .filter(j -> !com.jobpilot.web.AutoSender.neverApply(j)) // Shine: never applied to
                .filter(j -> !profiles.get().tooOld(j.getPostedAt()))
                .filter(j -> "link".equals(j.getSource())
                        || JobMatcher.experienceFit(j.getTitle(), j.getDescription(), profiles.get()) != null)
                .sorted(Comparator.comparingInt(Job::getScore).reversed()).toList();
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

    /** Answers for the questions the extension read from the form, in the same order. */
    public List<AnswerSheet.Item> answers(Long id, List<ApplyService.FormField> requested, boolean useAi) {
        List<ApplyService.FormField> fields = requested == null ? List.of() : requested;
        if (fields.size() > 200) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Too many fields");
        }
        return apply.answerFields(find(id), fields, useAi);
    }

    /** This job's tailored resume (or your original one), cover letter, or your photo, for the extension to attach. */
    public Download file(Long id, String kind) throws IOException {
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
        return new Download(Files.readAllBytes(path), name, type);
    }

    /**
     * How old the Manatal posting at {@code url} really is (estimated from its job number), for jobs that a job board
     * dated by when it re-listed them. Marks the job Skipped when it's older than your limit.
     */
    public PostingAge postingAge(Long id, String url) {
        Job job = find(id);
        Instant posted = manatal.postedAt(url, job.getTitle());
        if (posted == null) {
            return new PostingAge(null, false);
        }
        int days = (int) Duration.between(posted, Instant.now()).toDays();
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

    /** "Do this tab" on a page JobPilot doesn't know: saves it as a job so its questions can be answered. */
    public JobInfo fromPage(String url, String title, String pageText) {
        if (url == null || !url.matches("https?://.+")) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Not a web page");
        }
        String text = pageText == null ? "" : pageText;
        return info(links.fromBrowser(url, title, text.length() > 20_000 ? text.substring(0, 20_000) : text));
    }

    /** Links pasted in the extension's popup: read, tailored, then filled and submitted (like the Apply page's box). */
    public Map<String, Object> addLinks(String text) {
        var added = links.add(text);
        return Map.of("added", added.jobs().size(), "problems", added.problems());
    }

    /** The extension reached a company's form (often via a job board): that company's other jobs get searched too. */
    public Map<String, Object> discover(String url) {
        return Map.of("added", discovery.learn(url).stream().map(f -> f.board() + ":" + f.company()).toList());
    }

    /** "AIDA|full stack java engineer" for jobs you already applied to: the same posting can come from two sources. */
    private Set<String> applied() {
        return jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.APPLIED)).stream()
                .map(ExtensionJobService::sameJobKey).collect(Collectors.toSet());
    }

    private static boolean alreadyApplied(Job j, Set<String> applied) {
        return applied.contains(sameJobKey(j));
    }

    /** Company's first word and the title without "(Remote)"-style notes, so one posting seen twice matches. */
    public static String sameJobKey(Job j) {
        String company = j.getCompany() == null ? "" : j.getCompany().strip().toLowerCase(Locale.ROOT).split("\\s+")[0];
        if (company.isEmpty() || company.equals("unknown") || company.equals("confidential")) {
            return "#" + j.getId(); // no company name: can't tell two postings apart, so never "the same job"
        }
        // the title's words in order, without filler ("Dev", "Developer", "Remote"): ".Net + Angular (Full Stack)" and
        // ".net + Angular (Full stack Dev)" are the same posting; "Java Developer (CouchBase)" and "Java Developer" are not
        String title = j.getTitle() == null ? "" : Arrays.stream(j.getTitle().toLowerCase(Locale.ROOT)
                .split("[^a-z0-9]+"))
                .filter(w -> !w.isEmpty() && !Set.of("developer", "dev", "engineer", "remote", "india", "sr", "jr", "the", "and").contains(w))
                .distinct().sorted().collect(Collectors.joining(" "));
        return company + "|" + title;
    }

    public JobInfo info(Job j) {
        return new JobInfo(j.getId(), j.getTitle(), j.getCompany(), j.getLocation(), ApplyService.applyUrl(j),
                pdfs.file(j, PdfService.RESUME) != null, "link".equals(j.getSource()),
                JobMatcher.paidEnoughThere(j.getLocation(), j.getTitle() + "\n" + j.getDescription(), profiles.get()));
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

    /** The first job or internship on your resume (null when there's none). */
    public com.jobpilot.profile.ResumeExperience experience() {
        return com.jobpilot.profile.ResumeExperience.from(profiles.get().getResumeText());
    }

    /** Your graduation year from the Profile, or 0 when it isn't filled in. */
    public int gradYear() {
        String y = profiles.get().getGradYear();
        return y != null && y.strip().matches("\\d{4}") ? Integer.parseInt(y.strip()) : 0;
    }

    public String school() {
        String s = profiles.get().getSchool();
        return s == null ? "" : s.strip();
    }

    /** "B.Tech, Computer Science and Engineering – …" on the resume → "Computer Science"; that's also the fallback. */
    public String fieldOfStudy() {
        String r = profiles.get().getResumeText();
        if (r != null) {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)(computer science|information technology|electronics|electrical|mechanical|civil|data science|artificial intelligence)").matcher(r);
            if (m.find()) return Character.toUpperCase(m.group(1).charAt(0)) + m.group(1).substring(1);
        }
        return "Computer Science";
    }
}
