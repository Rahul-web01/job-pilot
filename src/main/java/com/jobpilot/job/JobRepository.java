package com.jobpilot.job;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JobRepository extends JpaRepository<Job, Long> {

    boolean existsByFingerprint(String fingerprint);

    boolean existsByUrlContaining(String part);

    Optional<Job> findByExternalKey(String externalKey);

    List<Job> findByCompanyDomain(String companyDomain);

    List<Job> findByStatusOrderByScoreDescFoundAtDesc(JobStatus status);

    /** The newest jobs with a description, for hand-labelling on the Ranking page. */
    List<Job> findTop50ByDescriptionIsNotNullOrderByFoundAtDesc();

    /** Per source: jobs kept, forms submitted, forms that needed you, average fit score (for the Stats page). */
    @org.springframework.data.jpa.repository.Query("select j.source, count(j), "
            + "sum(case when j.formAppliedAt is not null then 1 else 0 end), "
            + "sum(case when j.status = com.jobpilot.job.JobStatus.NEEDS_YOU then 1 else 0 end), avg(j.score) "
            + "from Job j group by j.source order by count(j) desc")
    List<Object[]> statsBySource();

    List<Job> findByStatusInOrderByStatusChangedAtDesc(List<JobStatus> statuses);

    long countByStatus(JobStatus status);

    long countByFoundAtAfter(java.time.Instant since);

    long countByFormAppliedAtAfter(java.time.Instant since);

    long countByFormAppliedAtIsNotNull();

    @Query("select j.source, count(j) from Job j group by j.source order by count(j) desc")
    List<Object[]> countBySource();

    @Query("select distinct j.source from Job j order by j.source")
    List<String> sources();
}
