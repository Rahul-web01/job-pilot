package com.jobpilot.web;

import java.io.IOException;
import java.util.List;
import java.util.Map;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;

import com.jobpilot.apply.AnswerSheet;
import com.jobpilot.apply.ApplyService;
import com.jobpilot.web.ext.BoardImportService;
import com.jobpilot.web.ext.ExtensionJobService;
import com.jobpilot.web.ext.ExtensionQueueService;
import com.jobpilot.web.ext.ExtensionStatusService;

/**
 * The small local API the JobPilot Chrome extension uses to fill a form you have open in your own browser.
 * Every call needs the extension's header, so ordinary web pages can't read your details from it
 * (a custom header makes the browser ask first, and JobPilot never says yes to other sites).
 * The work is done in the services in {@code com.jobpilot.web.ext}; the log and screenshot calls are in
 * {@link ExtensionLogController}.
 */
@Controller
public class ExtensionController {

    private static final String HEADER = ExtensionAuth.HEADER;

    private final ExtensionQueueService queue;
    private final ExtensionJobService jobs;
    private final ExtensionStatusService status;
    private final BoardImportService boards;

    public ExtensionController(ExtensionQueueService queue, ExtensionJobService jobs, ExtensionStatusService status,
            BoardImportService boards) {
        this.queue = queue;
        this.jobs = jobs;
        this.status = status;
        this.boards = boards;
    }

    // ---- used by the dashboard and the auto-sender ----

    public boolean isStopped() {
        return queue.isStopped();
    }

    public void stopAll() {
        queue.stopAll();
    }

    public void resume() {
        queue.resume();
    }

    public void queueFirst(Long id) {
        queue.queueFirst(id);
    }

    public void queue(List<Long> ids) {
        queue.queue(ids);
    }

    public boolean nothingWaiting() {
        return queue.nothingWaiting();
    }

    // ---- stop / run queue ----

    @GetMapping("/api/ext/stop")
    @ResponseBody
    public Map<String, Boolean> stopState(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        return Map.of("stop", queue.isStopped());
    }

    @PostMapping("/api/ext/stop")
    @ResponseBody
    public Map<String, Boolean> stopFromExtension(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        queue.stopAll();
        return Map.of("stop", true);
    }

    @PostMapping("/api/ext/run-request")
    @ResponseBody
    public ExtensionQueueService.RunRequest requestRun(@RequestHeader(value = HEADER, required = false) String header,
            @RequestBody ExtensionQueueService.RunRequest request) {
        ExtensionAuth.check(header);
        return queue.requestRun(request);
    }

    @GetMapping("/api/ext/run-request")
    @ResponseBody
    public ExtensionQueueService.RunRequest takeRun(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        return queue.takeRun();
    }

    // ---- jobs ----

    /** "Open the form" goes through here: remembers the job, then opens its application page. */
    @GetMapping("/jobs/{id}/open")
    public String open(@PathVariable Long id) {
        return "redirect:" + jobs.open(id);
    }

    @GetMapping("/api/ext/jobs")
    @ResponseBody
    public ExtensionJobService.Lookup lookup(@RequestHeader(value = HEADER, required = false) String header,
            @RequestParam(defaultValue = "") String url) {
        ExtensionAuth.check(header);
        return jobs.lookup(url);
    }

    public record AnswersRequest(List<ApplyService.FormField> fields, boolean useAi) {
    }

    @PostMapping("/api/ext/jobs/{id}/answers")
    @ResponseBody
    public List<AnswerSheet.Item> answers(@RequestHeader(value = HEADER, required = false) String header,
            @PathVariable Long id, @RequestBody AnswersRequest request) {
        ExtensionAuth.check(header);
        return jobs.answers(id, request.fields(), request.useAi());
    }

    /** The first job or internship on your resume, for Workday's Work Experience boxes (empty when there's none). */
    @GetMapping("/api/ext/experience")
    @ResponseBody
    public Map<String, Object> experience(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        com.jobpilot.profile.ResumeExperience e = jobs.experience();
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("gradYear", jobs.gradYear()); // Education's "To (Actual or Expected)"
        out.put("school", jobs.school());
        out.put("fieldOfStudy", jobs.fieldOfStudy());
        if (e != null) out.putAll(Map.of("title", e.title(), "company", e.company(), "fromMonth", e.fromMonth(), "fromYear", e.fromYear(),
                "toMonth", e.toMonth(), "toYear", e.toYear(), "current", e.current(), "description", e.description()));
        return out;
    }

    @GetMapping("/api/ext/jobs/{id}/files/{kind}")
    public ResponseEntity<byte[]> file(@RequestHeader(value = HEADER, required = false) String header,
            @PathVariable Long id, @PathVariable String kind) throws IOException {
        ExtensionAuth.check(header);
        ExtensionJobService.Download d = jobs.file(id, kind);
        return ResponseEntity.ok().contentType(d.type())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(d.name()).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .body(d.bytes());
    }

    @GetMapping("/api/ext/jobs/{id}/posting-age")
    @ResponseBody
    public ExtensionJobService.PostingAge postingAge(@RequestHeader(value = HEADER, required = false) String header,
            @PathVariable Long id, @RequestParam String url) {
        ExtensionAuth.check(header);
        return jobs.postingAge(id, url);
    }

    public record PageRequest(String url, String title, String text) {
    }

    @PostMapping("/api/ext/jobs/from-page")
    @ResponseBody
    public ExtensionJobService.JobInfo fromPage(@RequestHeader(value = HEADER, required = false) String header,
            @RequestBody PageRequest page) {
        ExtensionAuth.check(header);
        return jobs.fromPage(page.url(), page.title(), page.text());
    }

    public record LinksRequest(String text) {
    }

    @PostMapping("/api/ext/links")
    @ResponseBody
    public Map<String, Object> addLinks(@RequestHeader(value = HEADER, required = false) String header, @RequestBody LinksRequest req) {
        ExtensionAuth.check(header);
        return jobs.addLinks(req.text());
    }

    public record DiscoverRequest(String url) {
    }

    @PostMapping("/api/ext/discover")
    @ResponseBody
    public Map<String, Object> discover(@RequestHeader(value = HEADER, required = false) String header, @RequestBody DiscoverRequest req) {
        ExtensionAuth.check(header);
        return jobs.discover(req.url());
    }

    // ---- what the extension reports about a job ----

    public record SkipRequest(String reason) {
    }

    public record Questions(List<String> questions) {
    }

    public record NeedsLogin(String url) {
    }

    @PostMapping("/api/ext/jobs/{id}/gave-up")
    @ResponseBody
    public Map<String, String> gaveUp(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id) {
        ExtensionAuth.check(header);
        return status.gaveUp(id);
    }

    @PostMapping("/api/ext/jobs/{id}/skip")
    @ResponseBody
    public Map<String, String> skip(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) SkipRequest request) {
        ExtensionAuth.check(header);
        return status.skip(id, request == null ? null : request.reason());
    }

    @PostMapping("/api/ext/jobs/{id}/questions")
    @ResponseBody
    public Map<String, String> questions(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody Questions req) {
        ExtensionAuth.check(header);
        return status.questions(id, req.questions());
    }

    @PostMapping("/api/ext/jobs/{id}/needs-login")
    @ResponseBody
    public Map<String, String> needsLogin(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) NeedsLogin req) {
        ExtensionAuth.check(header);
        return status.needsLogin(id, req == null ? null : req.url());
    }

    @PostMapping("/api/ext/jobs/{id}/applied")
    @ResponseBody
    public Map<String, String> applied(@RequestHeader(value = HEADER, required = false) String header, @PathVariable Long id,
            @RequestBody(required = false) ExtensionStatusService.Confirmation confirmation) {
        ExtensionAuth.check(header);
        return status.applied(id, confirmation);
    }

    // ---- job sites read in your own Chrome (LinkedIn, Naukri, Wellfound) ----

    @GetMapping("/api/ext/boards/plan")
    @ResponseBody
    public BoardImportService.BoardPlan boardPlan(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        return boards.plan();
    }

    @PostMapping("/api/ext/boards/now")
    @ResponseBody
    public Map<String, String> boardsNow(@RequestHeader(value = HEADER, required = false) String header) {
        ExtensionAuth.check(header);
        return boards.readNow();
    }

    @PostMapping("/api/ext/boards/unknown")
    @ResponseBody
    public List<String> boardUnknown(@RequestHeader(value = HEADER, required = false) String header,
            @RequestBody List<BoardImportService.BoardRef> refs) {
        ExtensionAuth.check(header);
        return boards.unknown(refs);
    }

    @PostMapping("/api/ext/boards/jobs")
    @ResponseBody
    public Map<String, Object> boardJobs(@RequestHeader(value = HEADER, required = false) String header,
            @RequestBody List<BoardImportService.BoardJob> found) {
        ExtensionAuth.check(header);
        return boards.importJobs(found);
    }
}
