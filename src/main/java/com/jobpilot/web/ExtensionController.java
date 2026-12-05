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

    /** The job whose form you opened last from JobPilot, so the extension knows which job a page belongs to. */
    private volatile Long lastOpened;
    private volatile Instant lastOpenedAt = Instant.EPOCH;

    public ExtensionController(JobRepository jobs, ProfileService profiles, ApplyService apply, PdfService pdfs) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.apply = apply;
        this.pdfs = pdfs;
    }

    /** "Open the form" goes through here: remembers the job, then opens its application page. */
    @GetMapping("/jobs/{id}/open")
    public String open(@PathVariable Long id) {
        Job job = find(id);
        lastOpened = id;
        lastOpenedAt = Instant.now();
        return "redirect:" + ApplyService.applyUrl(job);
    }

    public record JobInfo(long id, String title, String company, String location, String applyUrl, boolean hasResume) {
    }

    public record Lookup(JobInfo match, List<JobInfo> jobs, boolean hasPhoto) {
    }

    /** Which job the page at {@code url} belongs to (if JobPilot can tell), plus every job ready to apply to. */
    @GetMapping("/api/ext/jobs")
    @ResponseBody
    public Lookup lookup(@RequestHeader(value = HEADER, required = false) String header,
            @RequestParam(defaultValue = "") String url) {
        check(header);
        List<Job> ready = jobs.findByStatusInOrderByStatusChangedAtDesc(List.of(JobStatus.SHORTLISTED, JobStatus.TAILORED))
                .stream().filter(j -> j.getTailorState() == TaskState.DONE)
                .sorted(java.util.Comparator.comparingInt(Job::getScore).reversed()).toList();
        Job match = ready.stream().filter(j -> samePage(url, ApplyService.applyUrl(j)) || samePage(url, j.getUrl()))
                .findFirst().orElse(null);
        if (match == null && lastOpened != null && Duration.between(lastOpenedAt, Instant.now()).toHours() < 3) {
            match = jobs.findById(lastOpened).orElse(null);
        }
        return new Lookup(match == null ? null : info(match), ready.stream().map(this::info).toList(), profiles.photo() != null);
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

    /** You submitted the form: marks the job Applied. */
    @PostMapping("/api/ext/jobs/{id}/applied")
    @ResponseBody
    public Map<String, String> applied(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id) {
        check(header);
        Job job = find(id);
        job.setStatus(JobStatus.APPLIED);
        job.setStatusChangedAt(Instant.now());
        job.setApplyMessage("Marked as applied on " + java.time.LocalDate.now() + " (from the extension).");
        jobs.save(job);
        return Map.of("status", "APPLIED");
    }

    private JobInfo info(Job j) {
        return new JobInfo(j.getId(), j.getTitle(), j.getCompany(), j.getLocation(), ApplyService.applyUrl(j),
                pdfs.file(j, PdfService.RESUME) != null);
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
