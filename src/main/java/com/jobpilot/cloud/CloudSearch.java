package com.jobpilot.cloud;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeanWrapperImpl;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileRepository;
import com.jobpilot.profile.ProfileService;
import com.jobpilot.search.JobSearchService;
import com.jobpilot.source.JobPosting;

import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Job search that keeps going while this laptop is off: a free GitHub Actions run every 2 hours starts JobPilot with
 * {@code --jobpilot.cloud-search=true}, searches with only your search settings (from a private repo secret, never
 * your Gmail password or personal details), writes the fitting jobs to found-jobs.json and stops.
 */
@Component
public class CloudSearch implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(CloudSearch.class);

    /** The only Profile settings that leave this laptop: what to search for and where. */
    static final List<String> SEARCH_FIELDS = List.of("experienceLevel", "yearsExperience", "targetTitles", "skills",
            "excludeTitleWords", "skipLocations", "locations", "focusPlaces", "greenhouseBoards", "leverCompanies",
            "remotiveSearches", "ashbyBoards", "kekaCompanies", "smartRecruitersCompanies", "manatalCompanies",
            "recruiteeCompanies", "breezyCompanies", "pinpointCompanies", "ripplingCompanies", "workdaySites", "maxJobAgeDays",
            "paidPlaces", "paidPlacesMinLpa");

    static final JsonMapper JSON = JsonMapper.builder().findAndAddModules().build();

    private final Environment env;
    private final ProfileService profiles;
    private final JobSearchService search;
    private final JobRepository jobs;
    private final ApplicationContext context;
    private final ProfileRepository profileRepo;

    public CloudSearch(Environment env, ProfileService profiles, JobSearchService search, JobRepository jobs, ApplicationContext context,
            ProfileRepository profileRepo) {
        this.profileRepo = profileRepo;
        this.env = env;
        this.profiles = profiles;
        this.search = search;
        this.jobs = jobs;
        this.context = context;
    }

    /** Your search settings as JSON, for the repo secret the cloud run reads. */
    public String exportSettings() {
        Profile p = profiles.get();
        BeanWrapperImpl w = new BeanWrapperImpl(p);
        Map<String, Object> out = new LinkedHashMap<>();
        for (String f : SEARCH_FIELDS) {
            if (w.isReadableProperty(f)) out.put(f, w.getPropertyValue(f));
        }
        return JSON.writeValueAsString(out);
    }

    /** A found job as the cloud run writes it. */
    public record Found(String source, String sourceId, String board, String company, String title, String location, String url,
            String description, Instant postedAt) {
        JobPosting posting() {
            return new JobPosting(source, sourceId, board, company, title, location, url, description, postedAt);
        }
    }

    static List<JobPosting> read(String json) {
        List<Found> found = JSON.readValue(json, new TypeReference<List<Found>>() { });
        return found.stream().map(Found::posting).toList();
    }

    @Override
    public void run(ApplicationArguments args) throws Exception {
        if (!env.getProperty("jobpilot.cloud-search", Boolean.class, false)) {
            return;
        }
        int code = 0;
        try {
            String settings = System.getenv("JOBPILOT_SEARCH_SETTINGS");
            if (settings == null || settings.isBlank()) throw new IllegalStateException("JOBPILOT_SEARCH_SETTINGS is not set");
            Map<String, Object> values = JSON.readValue(settings, new TypeReference<Map<String, Object>>() { });
            Profile p = profiles.get();
            BeanWrapperImpl w = new BeanWrapperImpl(p);
            for (var e : values.entrySet()) {
                if (SEARCH_FIELDS.contains(e.getKey()) && w.isWritableProperty(e.getKey())) w.setPropertyValue(e.getKey(), e.getValue());
            }
            profileRepo.save(p);
            search.runSearch();
            List<Found> out = new ArrayList<>();
            for (Job j : jobs.findAll()) {
                if (j.getStatus() == JobStatus.NOT_FIT || j.getStatus() == JobStatus.SKIPPED || j.getExternalKey() == null) continue;
                String key = j.getExternalKey();
                out.add(new Found(j.getSource(), key.substring(key.indexOf(':') + 1), j.getBoard(), j.getCompany(), j.getTitle(),
                        j.getLocation(), j.getUrl(), j.getDescription(), j.getPostedAt()));
            }
            Files.writeString(Path.of("found-jobs.json"), JSON.writeValueAsString(out));
            log.info("Cloud search: wrote {} fitting jobs to found-jobs.json", out.size());
        } catch (Exception e) {
            log.error("Cloud search failed", e);
            code = 1;
        }
        int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }
}
