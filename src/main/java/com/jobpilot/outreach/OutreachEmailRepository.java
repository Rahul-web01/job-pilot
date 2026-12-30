package com.jobpilot.outreach;

import java.time.Instant;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface OutreachEmailRepository extends JpaRepository<OutreachEmail, Long> {

    List<OutreachEmail> findByJobIdOrderByIdAsc(Long jobId);

    List<OutreachEmail> findAllByOrderByIdDesc();

    List<OutreachEmail> findByStatusOrderByCreatedAtDesc(OutreachStatus status);

    /** An address that bounced is kept as a FAILED email with this error, and never written to again. */
    boolean existsByToEmailIgnoreCaseAndErrorStartingWith(String toEmail, String error);

    List<OutreachEmail> findByToEmailIgnoreCaseAndStatusIn(String toEmail, java.util.Collection<OutreachStatus> statuses);

    long countBySentAtAfter(Instant since);

    boolean existsByFollowUpOfId(Long id);

    boolean existsByJobIdAndContactIdAndFollowUpOfIdIsNull(Long jobId, Long contactId);

    long countByStatus(OutreachStatus status);
}
