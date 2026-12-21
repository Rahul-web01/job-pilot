package com.jobpilot.inbox;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/** An email a company sent you about a job, with the reply JobPilot drafted (sent only when you press Send). */
@Entity
@Table(name = "inbox_reply", indexes = {
        @Index(name = "ix_inbox_msg", columnList = "messageId", unique = true),
        @Index(name = "ix_inbox_job", columnList = "jobId")
})
public class InboxReply {

    public enum State { NEW, SENT, DONE }

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;
    @Column(length = 500)
    private String messageId;
    private Long jobId;
    private Long outreachEmailId;
    private String fromEmail;
    private String fromName;
    @Column(length = 500)
    private String subject;
    @Lob
    @Column(columnDefinition = "CLOB")
    private String body;
    private Instant receivedAt;
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(30)")
    private ReplyKind kind;
    @Lob
    @Column(columnDefinition = "CLOB")
    private String draft;
    @Enumerated(EnumType.STRING)
    @Column(columnDefinition = "varchar(20)")
    private State state;
    private Instant sentAt;
    @Column(length = 1000)
    private String error;
    /** How it was matched to the job, e.g. "reply to your email" or "from acme.com". */
    private String matchedBy;

    public Long getId() { return id; }
    public String getMessageId() { return messageId; }
    public void setMessageId(String v) { this.messageId = v; }
    public Long getJobId() { return jobId; }
    public void setJobId(Long v) { this.jobId = v; }
    public Long getOutreachEmailId() { return outreachEmailId; }
    public void setOutreachEmailId(Long v) { this.outreachEmailId = v; }
    public String getFromEmail() { return fromEmail; }
    public void setFromEmail(String v) { this.fromEmail = v; }
    public String getFromName() { return fromName; }
    public void setFromName(String v) { this.fromName = v; }
    public String getSubject() { return subject; }
    public void setSubject(String v) { this.subject = v; }
    public String getBody() { return body; }
    public void setBody(String v) { this.body = v; }
    public Instant getReceivedAt() { return receivedAt; }
    public void setReceivedAt(Instant v) { this.receivedAt = v; }
    public ReplyKind getKind() { return kind; }
    public void setKind(ReplyKind v) { this.kind = v; }
    public String getDraft() { return draft; }
    public void setDraft(String v) { this.draft = v; }
    public State getState() { return state; }
    public void setState(State v) { this.state = v; }
    public Instant getSentAt() { return sentAt; }
    public void setSentAt(Instant v) { this.sentAt = v; }
    public String getError() { return error; }
    public void setError(String v) { this.error = v; }
    public String getMatchedBy() { return matchedBy; }
    public void setMatchedBy(String v) { this.matchedBy = v; }
}
