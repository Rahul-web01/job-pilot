package com.jobpilot.job;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface JobRepository extends JpaRepository<Job, Long> {

    boolean existsByFingerprint(String fingerprint);

    @Query("select count(j) from Job j where j.status in :statuses and (j.contactsCheckedAt is null or (j.contactsCheckedAt < :retry "
            + "and not exists (select 1 from com.jobpilot.outreach.Contact c where c.jobId = j.id)))")
    long countNeedingContacts(@org.springframework.data.repository.query.Param("statuses") java.util.Collection<JobStatus> statuses,
            @org.springframework.data.repository.query.Param("retry") Instant retry);

    /** Jobs whose HR emails were never looked for, or looked for before {@code retry} without finding any: ids only, newest first. */
    @Query("select j.id from Job j where j.status in :statuses and (j.contactsCheckedAt is null or (j.contactsCheckedAt < :retry "
            + "and not exists (select 1 from com.jobpilot.outreach.Contact c where c.jobId = j.id))) order by j.statusChangedAt desc")
    List<Long> idsNeedingContacts(@org.springframework.data.repository.query.Param("statuses") java.util.Collection<JobStatus> statuses,
            @org.springframework.data.repository.query.Param("retry") Instant retry, org.springframework.data.domain.Pageable page);

    boolean existsByUrlContaining(String part);

    Optional<Job> findByExternalKey(String externalKey);

    List<Job> findByCompanyDomain(String companyDomain);

    List<Job> findByStatusOrderByScoreDescFoundAtDesc(JobStatus status);

    /** The newest jobs with a description, for hand-labelling on the Ranking page. */
    List<Job> findTop50ByDescriptionIsNotNullOrderByFoundAtDesc();


    List<Job> findByStatusInOrderByStatusChangedAtDesc(List<JobStatus> statuses);

    long countByStatus(JobStatus status);

    long countByFoundAtAfter(java.time.Instant since);

    long countByFormAppliedAtAfter(java.time.Instant since);

    long countBySourceInAndFormAppliedAtAfter(java.util.Collection<String> sources, java.time.Instant since);

    long countByFormAppliedAtIsNotNull();

    @Query("select j.source, count(j) from Job j group by j.source order by count(j) desc")
    List<Object[]> countBySource();

    @Query("select distinct j.source from Job j order by j.source")
    List<String> sources();

    /** Only the score columns of one job. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("update Job j set j.score = :score, j.matchedSkills = :skills where j.id = :id")
    int updateScore(@org.springframework.data.repository.query.Param("id") Long id, @org.springframework.data.repository.query.Param("score") int score,
            @org.springframework.data.repository.query.Param("skills") String skills);

    /** Moves a job to another status only if it still has the status it was read with; 1 when it moved. */
    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.transaction.annotation.Transactional
    @Query("update Job j set j.status = :to, j.statusChangedAt = :at where j.id = :id and j.status = :from")
    int moveStatus(@org.springframework.data.repository.query.Param("id") Long id, @org.springframework.data.repository.query.Param("from") JobStatus from,
            @org.springframework.data.repository.query.Param("to") JobStatus to, @org.springframework.data.repository.query.Param("at") Instant at);
}
