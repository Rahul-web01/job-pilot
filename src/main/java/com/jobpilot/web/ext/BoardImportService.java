package com.jobpilot.web.ext;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;

import com.jobpilot.apply.LinkApplyService;
import com.jobpilot.job.JobRepository;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.BoardSearch;
import com.jobpilot.search.JobMatcher;
import com.jobpilot.search.JobSearchService;
import com.jobpilot.source.JobPosting;

/** Job sites read in your own Chrome (LinkedIn, Naukri, Wellfound): what to read, what is new, and importing what was read. */
@Service
public class BoardImportService {

    public record BoardPlan(List<BoardSearch.Search> searches, int pagesPerSite) {
    }

    public record BoardRef(String board, String id, String title) {
    }

    public record BoardJob(String board, String id, String url, String title, String company, String location, String text,
            Integer postedDays) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final BoardSearch boards;
    private final JobSearchService search;
    private final LinkApplyService links;
    private final ExtensionQueueService queue;

    public BoardImportService(JobRepository jobs, ProfileService profiles, BoardSearch boards, JobSearchService search,
            LinkApplyService links, ExtensionQueueService queue) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.boards = boards;
        this.search = search;
        this.links = links;
        this.queue = queue;
    }

    /** The search pages the extension should read now (empty when it isn't time). */
    public BoardPlan plan() {
        if (queue.isStopped()) {
            return new BoardPlan(List.of(), BoardSearch.PAGES_PER_SITE);
        }
        return new BoardPlan(boards.due(profiles.get()), BoardSearch.PAGES_PER_SITE);
    }

    /** Read the job sites on the extension's next check (the Search button does this too). */
    public Map<String, String> readNow() {
        boards.want();
        return Map.of("ok", "yes");
    }

    /** Of the jobs on a results page, the ones JobPilot hasn't seen (so known ones aren't opened again). */
    public List<String> unknown(List<BoardRef> refs) {
        var profile = profiles.get();
        // only jobs not seen before, and (when the list shows a title) only titles that could fit you: opening each
        // job page is the slow part of reading a job site
        return refs.stream().filter(r -> r.id() != null && jobs.findByExternalKey(r.board() + ":" + r.id()).isEmpty())
                .filter(r -> r.title() == null || r.title().isBlank() || JobMatcher.worthOpening(r.title(), profile))
                .map(BoardRef::id).distinct().toList();
    }

    /** Jobs the extension read on a job site: checked like every other job; good ones are tailored and applied to. */
    public Map<String, Object> importJobs(List<BoardJob> found) {
        List<JobPosting> postings = found.stream()
                .filter(b -> b.id() != null && b.title() != null && b.url() != null && b.url().matches("https://[^ ]+"))
                .map(b -> new JobPosting(b.board(), b.id(), b.board(),
                        b.company() == null || b.company().isBlank() ? companyOf(b.url()) : b.company().strip(), b.title().strip(),
                        b.location(), b.url(), b.text() == null ? "" : b.text().length() > 20_000 ? b.text().substring(0, 20_000) : b.text(),
                        b.postedDays() == null ? null : Instant.now().minus(Duration.ofDays(b.postedDays()))))
                .toList();
        // a job on a site that signed you out waits (its run would end at once); Glassdoor pages are never job pages
        java.util.Set<String> waiting = new java.util.HashSet<>(com.jobpilot.web.SignInNotice.sites());
        List<Long> good = search.addFromBrowser(postings.stream().filter(p -> !p.url().contains("glassdoor.")).toList(),
                profiles.get().getAutoMinScore()).stream()
                .filter(id -> jobs.findById(id).map(j -> !waiting.contains(String.valueOf(com.jobpilot.web.AutoSender.host(j.getUrl())))).orElse(false))
                .toList();
        links.tailorAndSend(good);
        return Map.of("read", postings.size(), "applying", good.size());
    }

    private static String companyOf(String url) {
        String c = LinkApplyService.companyFromAddress(url);
        return c == null || c.isBlank() ? "Unknown company" : c;
    }
}
