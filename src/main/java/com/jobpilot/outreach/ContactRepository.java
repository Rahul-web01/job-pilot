package com.jobpilot.outreach;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface ContactRepository extends JpaRepository<Contact, Long> {

    List<Contact> findByJobIdOrderByConfidenceDescIdAsc(Long jobId);

    /** Every job that has at least one address. */
    @org.springframework.data.jpa.repository.Query("select distinct c.jobId from Contact c")
    java.util.Set<Long> jobIdsWithContacts();

    Optional<Contact> findByJobIdAndEmailIgnoreCase(Long jobId, String email);

    List<Contact> findByEmailIgnoreCase(String email);

    List<Contact> findTop150BySourceAndCheckedAtIsNullOrderByIdDesc(ContactSource source);

    long countByCreatedAtAfter(java.time.Instant since);
}
