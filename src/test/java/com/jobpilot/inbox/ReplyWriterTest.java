package com.jobpilot.inbox;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

class ReplyWriterTest {

    private static Profile profile() {
        Profile p = new Profile();
        p.setFirstName("Rahul");
        p.setLastName("Singh");
        p.setPhone("9000000000");
        p.setLinkedinUrl("https://www.linkedin.com/in/example/");
        p.setDegree("B.Tech");
        p.setDiscipline("Computer Science");
        p.setGradMonth("May");
        p.setGradYear("2027");
        p.setExpectedSalary("6 LPA");
        return p;
    }

    private static Job job() {
        Job j = new Job();
        j.setTitle("Software Engineer");
        j.setCompany("NECSWS");
        j.setLocation("Hyderabad, India");
        return j;
    }

    private static String reply(String from, String subject, String body) {
        InboxReply r = new InboxReply();
        r.setFromName(from);
        r.setSubject(subject);
        r.setBody(body);
        return ReplyWriter.write(ReplyClassifier.classify(subject, body), r, job(), profile());
    }

    @Test
    void answersTheirQuestionFromTheJob() {
        String body = "Hi Rahul\nThanks for your email. Your enquiry has come through to the UK Recruitment team, can I please check, "
                + "did you apply for a role based in India? If so, I will direct you to our team in India.\nMany Thanks\nHannah";
        assertThat(ReplyClassifier.classify("Fw: Application", body)).isEqualTo(ReplyKind.NEEDS_INFO);
        String text = reply("Hannah Heathcote", "Fw: Application", body);
        assertThat(text).startsWith("Hi Hannah,").contains("Yes, I applied for the Software Engineer role based in Hyderabad, India.")
                .doesNotContain("[Please answer");
    }

    @Test
    void applyOnTheirSiteGivesTheLinkBack() {
        String body = "Hi Rahul,\nThank you for reaching out. To move forward with your application, please submit your profile directly via forge.thealteroffice.com.\nBest regards";
        assertThat(ReplyClassifier.classify("Re: Application", body)).isEqualTo(ReplyKind.APPLY_ON_SITE);
        assertThat(reply("Careers The Alter Office", "Re: Application", body)).startsWith("Hi NECSWS team,")
                .contains("through forge.thealteroffice.com today");
    }

    @Test
    void supportDeskAsksForTheHrAddress() {
        String body = "Hi Rahul, This channel is dedicated to Product Support for our customers and is not the appropriate channel for this request. "
                + "Please reach out directly to our HR team at the Noida office.";
        assertThat(ReplyClassifier.classify("Re: Application", body)).isEqualTo(ReplyKind.WRONG_CONTACT);
        assertThat(reply("Ashwin Nath", "Re: Application", body)).contains("share the email address of your HR");
    }

    @Test
    void confirmsTheOfferedSlot() {
        String body = "Hi Rahul,\nWe'd like to schedule a technical interview.\nTuesday, 29th Dec at 11:00 AM IST\nWednesday, 30th Dec at 3 PM IST\nJoin: https://meet.google.com/abc-defg-hij";
        String text = reply("Priya", "Interview", body);
        assertThat(text).contains("The time you suggested works for me: Tuesday, 29th Dec at 11:00 AM IST")
                .contains("join using the link you shared").contains("other times you mentioned");
    }

    @Test
    void namesTheTestAndDeadline() {
        String text = reply("HR", "Next step", "Please complete the HackerRank coding test within 48 hours.");
        assertThat(text).contains("complete the HackerRank assessment within 48 hours");
    }

    @Test
    void answersSalaryAndNoticeAndMarksTheUnknown() {
        String text = reply("Neha", "Re: Application", "Could you please share your current CTC and expected CTC?\nWhat is your notice period?\nDo you know Kotlin?");
        assertThat(text).contains("- As a fresher I don't have a current CTC. My expected CTC is 6 LPA")
                .contains("join full time after graduating in May 2027").contains("[Please answer: Do you know Kotlin?]");
    }

    @Test
    void noReplyForBouncesRatingsAndConfirmations() {
        assertThat(ReplyClassifier.classify("Application", "We couldn't deliver your recent email to careers@amazon.jobs because the recipient address doesn't exist"))
                .isEqualTo(ReplyKind.BOUNCED);
        assertThat(ReplyClassifier.classify("Re: Application", "Rate your conversation. Help us understand how we are doing")).isEqualTo(ReplyKind.AUTO_REPLY);
        assertThat(ReplyClassifier.classify("Application to Huvo AI successfully submitted", "Your application has been submitted! If there's a match, we will make an email introduction."))
                .isEqualTo(ReplyKind.AUTO_REPLY);
    }

    @Test
    void resendsOneFile() {
        String body = "Error: multiple files attached. You have sent us multiple files and we can't tell which one is your resume. Please try again, sending only a single file.";
        assertThat(ReplyClassifier.classify("Re: Application", body)).isEqualTo(ReplyKind.NEEDS_INFO);
        assertThat(reply("SupportYourApp", "Re: Application", body)).contains("attached my resume as a single PDF");
    }

    @Test
    void ownQuotedQuestionIsNotTheirs() {
        String body = "Hi Rahul, This channel is dedicated to Product Support for our customers. Please reach out directly to our HR team.\n"
                + "Rahul Singh, Dec 21\nWould you be open to considering me, or passing them on to the hiring manager?";
        InboxReply r = new InboxReply();
        r.setFromName("Ashwin Nath");
        r.setBody(body);
        String yours = "I've attached my resume and a cover letter. Would you be open to\nconsidering me, or passing them on to the hiring manager?";
        String text = ReplyWriter.write(ReplyClassifier.classify("Re: Application", body), r, job(), profile(), yours);
        assertThat(text).doesNotContain("[Please answer");
    }

    @Test
    void wrappedApplyOnSiteAndMailboxRefusal() {
        String body = "Hi Rahul,\nThank you for reaching out. To move forward with your application, please submit\nyour profile directly via forge.thealteroffice.com.";
        assertThat(ReplyClassifier.classify("Re: Application", body)).isEqualTo(ReplyKind.APPLY_ON_SITE);
        String paypal = "Thank you for your interest in working at PayPal. Unfortunately, we do not accept applications through this mailbox. "
                + "Please visit PayPal careers [https://paypal.eightfold.ai/careers] to search and apply.";
        assertThat(ReplyClassifier.classify("Application", paypal)).isEqualTo(ReplyKind.APPLY_ON_SITE);
        assertThat(reply("PayPal Technology", "Application", paypal)).contains("through https://paypal.eightfold.ai/careers today");
    }
}
