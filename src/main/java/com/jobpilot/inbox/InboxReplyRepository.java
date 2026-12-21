package com.jobpilot.inbox;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface InboxReplyRepository extends JpaRepository<InboxReply, Long> {
    boolean existsByMessageId(String messageId);
    List<InboxReply> findAllByOrderByReceivedAtDesc();
    List<InboxReply> findByJobIdOrderByReceivedAtDesc(Long jobId);
}
