package com.jobpilot.search;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;
import com.jobpilot.job.JobStatus;
import com.jobpilot.profile.Profile;
import com.jobpilot.profile.ProfileService;

/**
 * Which skills keep coming up in the jobs that fit you but aren't in your profile or resume: a learning list ordered
 * by how many of your jobs ask for each, worked out from jobs JobPilot already saved (no AI, no extra searching).
 */
@Service
public class SkillGapService {

    /** Jobs that fit you: the ones JobPilot kept, whatever happened to them since. */
    static final Set<JobStatus> FITTING = EnumSet.of(JobStatus.SHORTLISTED, JobStatus.TAILORED, JobStatus.NEEDS_YOU,
            JobStatus.APPLIED, JobStatus.EMAILED, JobStatus.INTERVIEW, JobStatus.OFFER, JobStatus.REJECTED);

    public record Demand(String skill, String learnUrl, int jobs, int percent, boolean youHaveIt, List<Long> exampleJobIds) {
    }

    public record Report(int jobsRead, List<Demand> gaps, List<Demand> strengths) {
    }

    private final JobRepository jobs;
    private final ProfileService profiles;

    public SkillGapService(JobRepository jobs, ProfileService profiles) {
        this.jobs = jobs;
        this.profiles = profiles;
    }

    public Report report(int days) {
        Instant since = Instant.now().minus(Duration.ofDays(days));
        List<Job> recent = jobs.findByStatusInOrderByStatusChangedAtDesc(List.copyOf(FITTING)).stream()
                .filter(j -> j.getDescription() != null && j.getFoundAt() != null && j.getFoundAt().isAfter(since)).toList();
        return report(recent, profiles.get());
    }

    static Report report(List<Job> recent, Profile p) {
        String yours = (p.getSkills() == null ? "" : p.getSkills()) + "\n" + (p.getResumeText() == null ? "" : p.getResumeText());
        int[] counts = new int[SkillVocabulary.ALL.size()];
        List<List<Long>> examples = new ArrayList<>();
        SkillVocabulary.ALL.forEach(s -> examples.add(new ArrayList<>()));
        for (Job j : recent) {
            String text = j.getTitle() + "\n" + j.getDescription();
            for (int i = 0; i < counts.length; i++) {
                if (SkillVocabulary.mentioned(text, SkillVocabulary.ALL.get(i))) {
                    counts[i]++;
                    if (examples.get(i).size() < 3) examples.get(i).add(j.getId());
                }
            }
        }
        List<Demand> gaps = new ArrayList<>(), strengths = new ArrayList<>();
        int n = recent.size();
        for (int i = 0; i < counts.length; i++) {
            // a skill asked by one job in fifty isn't worth learning for the search
            if (counts[i] < 2 || counts[i] * 50 < n) continue;
            SkillVocabulary.Skill sk = SkillVocabulary.ALL.get(i);
            boolean have = SkillVocabulary.mentioned(yours, sk);
            Demand d = new Demand(sk.name(), sk.learnUrl(), counts[i], Math.round(100f * counts[i] / Math.max(1, n)), have, examples.get(i));
            (have ? strengths : gaps).add(d);
        }
        Comparator<Demand> most = Comparator.comparingInt(Demand::jobs).reversed();
        gaps.sort(most);
        strengths.sort(most);
        return new Report(n, gaps.stream().limit(15).toList(), strengths.stream().limit(15).toList());
    }
}
