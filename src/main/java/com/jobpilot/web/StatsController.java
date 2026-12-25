package com.jobpilot.web;

import com.jobpilot.job.JobRepository;
import com.jobpilot.search.JobSearchService;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.Timer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;

/** Numbers about JobPilot itself: how each source performs and how often form filling succeeds per site. */
@Controller
public class StatsController {

    public record SourceRow(String source, long kept, long submitted, long neededYou, double avgScore,
            int fetched, int matched, int added, double avgFetchSeconds, long failures) {
        /** Of the forms JobPilot tried on this site, the share that were submitted. */
        public String fillRate() {
            long tried = submitted + neededYou;
            return tried == 0 ? "-" : Math.round(100.0 * submitted / tried) + "%";
        }
    }

    private final JobRepository jobs;
    private final JobSearchService search;
    private final MeterRegistry meters;

    public StatsController(JobRepository jobs, JobSearchService search, MeterRegistry meters) {
        this.jobs = jobs;
        this.search = search;
        this.meters = meters;
    }

    @GetMapping("/stats")
    public String stats(Model model) {
        var last = search.getLastRun();
        Map<String, int[]> perSource = last == null ? Map.of() : last.perSource();
        List<SourceRow> rows = new ArrayList<>();
        for (Object[] r : jobs.statsBySource()) {
            String source = (String) r[0];
            int[] c = perSource.getOrDefault(source, new int[3]);
            Timer ok = meters.find("jobpilot.source.fetch").tags("source", source, "outcome", "ok").timer();
            long failures = meters.find("jobpilot.source.fetch").tags("source", source).timers().stream()
                    .filter(t -> !"ok".equals(t.getId().getTag("outcome"))).mapToLong(Timer::count).sum();
            rows.add(new SourceRow(source, n(r[1]), n(r[2]), n(r[3]), r[4] == null ? 0 : ((Number) r[4]).doubleValue(),
                    c[0], c[1], c[2], ok == null ? 0 : ok.mean(TimeUnit.SECONDS), failures));
        }
        model.addAttribute("tab", "stats");
        model.addAttribute("rows", rows);
        model.addAttribute("lastRun", last);
        return "stats";
    }

    private static long n(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
