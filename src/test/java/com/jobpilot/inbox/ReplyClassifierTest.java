package com.jobpilot.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class ReplyClassifierTest {

    @Test
    void readsCommonReplies() {
        assertThat(ReplyClassifier.classify("Interview invitation", "Please share your availability for a 30 minute call.")).isEqualTo(ReplyKind.INTERVIEW);
        assertThat(ReplyClassifier.classify("Your application", "Unfortunately we have decided to move forward with other candidates.")).isEqualTo(ReplyKind.REJECTED);
        assertThat(ReplyClassifier.classify("Next step", "Please complete the HackerRank coding test within 3 days.")).isEqualTo(ReplyKind.ASSESSMENT);
        assertThat(ReplyClassifier.classify("Automatic reply: Application", "I am out of office until Monday.")).isEqualTo(ReplyKind.AUTO_REPLY);
        assertThat(ReplyClassifier.classify("Offer", "We are pleased to offer you the role.")).isEqualTo(ReplyKind.OFFER);
        assertThat(ReplyClassifier.classify("Re: Application", "Could you please share your expected CTC and notice period?")).isEqualTo(ReplyKind.NEEDS_INFO);
        assertThat(ReplyClassifier.classify("Delivery Status Notification (Failure)", "Address not found")).isEqualTo(ReplyKind.BOUNCED);
        assertThat(ReplyClassifier.classify("[Request received] Ticket # 519649. Application", "Please share details")).isEqualTo(ReplyKind.AUTO_REPLY);
        assertThat(ReplyClassifier.classify("Thank you for applying", "We have received your application.")).isEqualTo(ReplyKind.RECEIVED);
    }

    @Test
    void ignoresQuotedText() {
        String body = "Thanks, noted.\n\nOn Mon, 21 Dec 2026 at 10:00, Rahul wrote:\n> I'd love an interview";
        assertThat(ReplyClassifier.classify("Re: Application", body)).isEqualTo(ReplyKind.OTHER);
    }
}
