package com.jobpilot.inbox;

/** What a company's reply means for your application. */
public enum ReplyKind {
    INTERVIEW("Interview"),
    ASSESSMENT("Test / assignment"),
    OFFER("Offer"),
    NEEDS_INFO("Asks for something"),
    REJECTED("Rejected"),
    RECEIVED("Application received"),
    BOUNCED("Address doesn't exist"),
    AUTO_REPLY("Auto-reply"),
    OTHER("Other"),
    APPLY_ON_SITE("Apply on their site"),
    WRONG_CONTACT("Wrong inbox");

    private final String label;

    ReplyKind(String label) {
        this.label = label;
    }

    public String getLabel() {
        return label;
    }

    /** Replies worth answering. */
    public boolean wantsReply() {
        return this == INTERVIEW || this == ASSESSMENT || this == OFFER || this == NEEDS_INFO || this == OTHER;
    }
}
