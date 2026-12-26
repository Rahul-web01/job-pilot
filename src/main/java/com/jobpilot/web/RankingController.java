package com.jobpilot.web;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.ranking.EmbeddingClient.EmbeddingUnavailableException;
import com.jobpilot.search.ranking.RankingEvaluator;
import com.jobpilot.search.ranking.RankingStrategy;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

/**
 * Measures ranking quality: you label jobs good or bad, and each {@link RankingStrategy} is scored by precision@10
 * (how many of its 10 top-ranked labelled jobs you called good). Labels live in data/ranking-labels.csv.
 */
@Controller
public class RankingController {

    public record Result(String strategy, String precision, String note) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;
    private final List<RankingStrategy> strategies;

    public RankingController(JobRepository jobs, ProfileService profiles, List<RankingStrategy> strategies) {
        this.jobs = jobs;
        this.profiles = profiles;
        this.strategies = strategies;
    }

    @GetMapping("/ranking")
    public String page(Model model) {
        Map<Long, Boolean> labels = labels();
        Profile profile = profiles.get();
        List<Job> labelled = labels.isEmpty() ? List.of() : jobs.findAllById(labels.keySet());
        Map<Job, Boolean> good = new LinkedHashMap<>();
        labelled.forEach(j -> good.put(j, labels.get(j.getId())));
        List<Result> results = new ArrayList<>();
        for (RankingStrategy s : strategies) {
            try {
                double p = RankingEvaluator.precisionAtK(labelled, good, j -> s.score(j, profile), 10);
                results.add(new Result(s.name(), labelled.size() < 10 ? "-" : Math.round(p * 100) + "%", ""));
            } catch (EmbeddingUnavailableException e) {
                results.add(new Result(s.name(), "-", e.getMessage()));
            }
        }
        model.addAttribute("tab", "ranking");
        model.addAttribute("results", results);
        model.addAttribute("labelledCount", labels.size());
        model.addAttribute("toLabel", jobs.findTop50ByDescriptionIsNotNullOrderByFoundAtDesc());
        model.addAttribute("labels", labels);
        return "ranking";
    }

    @PostMapping("/ranking/label")
    public String label(@RequestParam long jobId, @RequestParam boolean good) {
        Map<Long, Boolean> labels = labels();
        labels.put(jobId, good);
        StringBuilder csv = new StringBuilder("job_id,good\n");
        labels.forEach((id, g) -> csv.append(id).append(',').append(g).append('\n'));
        try {
            Files.writeString(file(), csv);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return "redirect:/ranking";
    }

    private Path file() {
        return profiles.dataDir().resolve("ranking-labels.csv");
    }

    private Map<Long, Boolean> labels() {
        Map<Long, Boolean> labels = new LinkedHashMap<>();
        try {
            if (Files.exists(file())) {
                for (String line : Files.readAllLines(file())) {
                    String[] p = line.split(",");
                    if (p.length == 2 && p[0].matches("\\d+")) {
                        labels.put(Long.parseLong(p[0]), Boolean.parseBoolean(p[1]));
                    }
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return labels;
    }
}
