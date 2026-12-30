package com.jobpilot.apply;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.jobpilot.job.Job;
import com.jobpilot.profile.Profile;

/** Questions and options copied from real Greenhouse forms (GitLab, Stripe, Rubrik); the profile is made up. */
class QuestionAnswererTest {

    static Profile profile() {
        Profile p = new Profile();
        p.setFirstName("Asha");
        p.setLastName("Verma");
        p.setCity("Pune");
        p.setCountry("India");
        p.setNeedsSponsorship("No");
        p.setSchool("Example University");
        p.setDegree("B.Tech");
        p.setDiscipline("Computer Science and Engineering");
        p.setStartYear("2023");
        p.setGradYear("2027");
        p.setCurrentCompany("Acme");
        p.setCurrentTitle("Java Intern");
        p.setPrimaryLanguage("Java with Spring Boot");
        p.setOpenSourceLinks("https://github.com/asha/ledger");
        p.setLinkedinUrl("https://linkedin.com/in/asha");
        p.setFullTimeStart("July 2027");
        p.setInternshipAvailable("Yes");
        p.setOnsiteOk("Yes");
        p.setOfferDeadlines("No active offer deadlines.");
        p.setCustomAnswers("hackerrank profile = https://hackerrank.com/asha");
        return p;
    }

    static Job job(String company, String location) {
        Job j = new Job();
        j.setCompany(company);
        j.setLocation(location);
        return j;
    }

    private static String pick(QuestionAnswerer a, String label, String... options) {
        return ValueResolver.best(List.of(options), a.answer(label));
    }

    @Test
    void g2iQuestions() {
        var a = new QuestionAnswerer(profile(), job("G2i", "Remote"));
        assertThat(pick(a, "Where are you from?", "United States", "India", "Brazil")).isEqualTo("India");
        assertThat(pick(a, "How would you describe your written English?", "Basic", "Intermediate", "Fluent", "Native")).isEqualTo("Fluent");
        assertThat(pick(a, "Preferred languages (select up to 5)", "Spanish", "English", "Hindi")).isEqualTo("English");
        assertThat(pick(a, "Phone Device Type *", "Home", "Mobile", "Work")).isEqualTo("Mobile");
    }

    @Test
    void gitlabQuestions() {
        var a = new QuestionAnswerer(profile(), job("GitLab", "Bangalore, India"));
        assertThat(pick(a, "Are you located in India?*", "Yes", "No")).isEqualTo("Yes");
        assertThat(pick(a, "Will you now or in the future require sponsorship for a visa to remain in your current location?*",
                "No", "Yes, Netherlands Highly Skilled Migrant Visa", "Yes, EU Blue Card")).isEqualTo("No");
        assertThat(pick(a, "Have you previously worked at or consulted for GitLab?*", "Yes", "No")).isEqualTo("No");
        assertThat(pick(a, "Are you subject to any employment agreements and/or post-employment restrictions?*", "Yes", "No"))
                .isEqualTo("No");
        assertThat(a.answer("What is your current country of residence?*").text()).isEqualTo("India");
        assertThat(a.answer("Please share links of any open source projects you own or have made contributions to*").text())
                .isEqualTo("https://github.com/asha/ledger");
        assertThat(a.answer("What is your primary programming language and/or framework?").text()).isEqualTo("Java with Spring Boot");
        assertThat(a.answer("What's the name you'd prefer us to use throughout the interview process?").text()).isEqualTo("Asha");
    }

    @Test
    void stripeQuestions() {
        var a = new QuestionAnswerer(profile(), job("Stripe", "Bengaluru"));
        assertThat(pick(a, "Do you require visa sponsorship, now or in the future, to continue working in the country where this role is based?",
                "Yes, I will require visa sponsorship now or in the future to continue working in the country where this role is based.",
                "No, I do not require visa sponsorship now or in the future to continue working in the country where this role is based."))
                .startsWith("No, I do not");
        assertThat(pick(a, "Are you currently eligible to work in India?",
                "Yes, I am currently eligible to work in the country where this role is based.",
                "No, I am not currently eligible to work in the country where this role is based.")).startsWith("Yes, I am");
        var start = a.answer("When are you available to start full-time?");
        assertThat(ValueResolver.all(List.of("Q4 2026 (October - December)", "Q1 2027 (January - March)",
                "Q2 2027 (April - June)", "Q3 2027 (July - September)"), start)).containsExactly("Q3 2027 (July - September)");
        assertThat(pick(a, "Degree", "High School", "Associate's Degree", "Bachelor's Degree", "Master's Degree"))
                .isEqualTo("Bachelor's Degree");
        assertThat(pick(a, "Discipline", "Biology", "Computer Engineering", "Computer Science")).isEqualTo("Computer Science");
        assertThat(a.answer("End date year").text()).isEqualTo("2027");
        assertThat(a.answer("Start date year").text()).isEqualTo("2023");
        assertThat(a.answer("Who is your current or previous employer?").text()).isEqualTo("Acme");
        assertThat(a.answer("What is your current or previous job title?").text()).isEqualTo("Java Intern");
        assertThat(a.answer("Do you have an active offer deadline or another recruiting-process deadline we should be aware of?").text())
                .isEqualTo("No active offer deadlines.");
        assertThat(pick(a, "Do you opt-in to receive WhatsApp messages from Stripe Recruiting?", "Yes", "No")).isEqualTo("No");
    }

    @Test
    void rubrikQuestions() {
        var a = new QuestionAnswerer(profile(), job("Rubrik", "Bangalore"));
        assertThat(pick(a, "Are you currently or have you ever been employed by Rubrik or contracted to provide services to Rubrik?",
                "I have never been employed by Rubrik or contracted to provide services to Rubrik",
                "I am currently a full/part-time employee for Rubrik", "I was previously a contractor for Rubrik"))
                .startsWith("I have never");
        assertThat(pick(a, "Will you be available to take up an ONSITE internship in the month of January 2027 to May 2027?", "Yes", "No"))
                .isEqualTo("Yes");
        assertThat(a.answer("What is the name of your current employer?").text()).isEqualTo("Acme");
    }

    @Test
    void leavesAgreementsDiversityAndUnknownFactsToYou() {
        var a = new QuestionAnswerer(profile(), job("Rubrik", "Bangalore"));
        assertThat(a.answer("Please Review the NDA and indicate your agreement by typing your full name below").skip())
                .isEqualTo(QuestionAnswerer.Skip.LEGAL);
        assertThat(a.answer("I acknowledge that I have read Rubrik’s Candidate Privacy Notice").skip()).isEqualTo(QuestionAnswerer.Skip.LEGAL);
        // identity questions: the form's own "prefer not to say", never a guess
        assertThat(a.answer("Gender").text()).isEqualTo("Prefer not to say");
        assertThat(a.answer("Veteran Status").text()).isEqualTo("Prefer not to say");
        // known questions with an empty Profile box are never guessed (and never sent to the AI)
        assertThat(a.answer("CGPA/GPA").skip()).isEqualTo(QuestionAnswerer.Skip.NO_ANSWER);
        assertThat(a.answer("Codeforces Rating").skip()).isEqualTo(QuestionAnswerer.Skip.NO_ANSWER);
        assertThat(a.answer("Why do you want to work at Rubrik?").skip()).isEqualTo(QuestionAnswerer.Skip.UNKNOWN);
    }

    @Test
    void yourOwnAnswersComeFirst() {
        var a = new QuestionAnswerer(profile(), job("Acme", "Pune"));
        var ans = a.answer("Link to your HackerRank profile");
        assertThat(ans.text()).isEqualTo("https://hackerrank.com/asha");
        assertThat(ans.source()).isEqualTo(QuestionAnswerer.Source.YOUR_ANSWERS);
    }

    @Test
    void onlyOpenQuestionsGoToTheAi() {
        assertThat(ValueResolver.openQuestion("Why do you want to work at Rubrik?")).isTrue();
        assertThat(ValueResolver.openQuestion("Past Internship")).isTrue();
        assertThat(ValueResolver.openQuestion("Are you willing to relocate?")).isFalse();
        assertThat(ValueResolver.openQuestion("Codeforces Rating")).isFalse();
    }

    @Test
    void kekaQuestions() {
        Profile p = profile();
        p.setExperienceLevel("FRESHER");
        p.setYearsExperience("0");
        p.setNoticePeriod("Immediate");
        p.setExpectedSalary("8LPA");
        var a = new QuestionAnswerer(p, job("CloudThat", "Hyderabad, India"));
        assertThat(a.answer("Current Salary").text()).isEqualTo("0");
        assertThat(a.answer("Expected Salary").text()).isEqualTo("8LPA");
        assertThat(a.answer("Available To Join (in days)").text()).isEqualTo("0");
        assertThat(pick(a, "Experience (in years)", "0", "1", "2", "3")).isEqualTo("0");

        p.setExperienceLevel("EXPERIENCED");
        // your expected salary is never given as your current one
        assertThat(new QuestionAnswerer(p, job("CloudThat", "Pune")).answer("Current Salary").answered()).isFalse();
    }

    @Test
    void numbersForNumberOnlyBoxes() {
        assertThat(QuestionAnswerer.numeric("8LPA")).isEqualTo("800000");
        assertThat(QuestionAnswerer.numeric("6.5 lakh")).isEqualTo("650000");
        assertThat(QuestionAnswerer.numeric("Immediate")).isEqualTo("0");
        assertThat(QuestionAnswerer.numeric("30 days")).isEqualTo("30");
        assertThat(QuestionAnswerer.numeric("50k")).isEqualTo("50000");
        assertThat(QuestionAnswerer.numeric("Negotiable")).isEqualTo("Negotiable");
    }

    @Test
    void incomeNationalityAndBirthDate() {
        Profile p = profile();
        p.setExpectedSalary("8LPA");
        var a = new QuestionAnswerer(p, job("Keywords Studios", "Pune"));
        assertThat(a.answer("Income Expectations").text()).isEqualTo("8LPA");
        // left for you until you fill them in on your Profile
        assertThat(a.answer("What is your Nationality?").skip()).isEqualTo(QuestionAnswerer.Skip.DEMOGRAPHIC);
        assertThat(a.answer("What is your date of birth?").skip()).isEqualTo(QuestionAnswerer.Skip.DEMOGRAPHIC);

        p.setNationality("Indian");
        p.setDateOfBirth("2004-03-15");
        a = new QuestionAnswerer(p, job("SIHAMCO", "Pune"));
        assertThat(pick(a, "What is your Nationality?", "Saudi", "Indian", "Other")).isEqualTo("Indian");
        assertThat(a.answer("What is your date of birth?").text()).isEqualTo("15/03/2004");
        assertThat(a.answer("Gender").text()).isEqualTo("Prefer not to say");
    }

    @Test
    void projectLinksAreLinksNotEssays() {
        var a = new QuestionAnswerer(profile(), job("Docyt", "Noida"));
        assertThat(a.answer("Link to a project you shipped").text()).isEqualTo("https://github.com/asha/ledger");
        assertThat(ValueResolver.openQuestion("Link to a project you shipped")).isFalse();
    }

    @Test
    void yourOwnAnswerWithReasonStillPicksYesOrNo() {
        Profile p = profile();
        p.setCustomAnswers("passport = No, I don't have a passport yet. I have no criminal record.");
        var a = new QuestionAnswerer(p, job("SIHAMCO", "Riyadh"));
        String q = "Do you have a valid passport (More than 1 year validity), clear criminal record and clear health record?";
        assertThat(a.answer(q).text()).isEqualTo("No, I don't have a passport yet. I have no criminal record.");
        assertThat(pick(a, q, "Yes", "No")).isEqualTo("No");
    }

    @Test
    void addressIsYourCityAndCountry() {
        Profile p = profile();
        p.setCity("Lucknow");
        p.setCountry("India");
        var a = new QuestionAnswerer(p, job("Navaratan", "Hyderabad"));
        assertThat(a.answer("Address").text()).isEqualTo("Lucknow, India");
        assertThat(a.answer("Current address").text()).isEqualTo("Lucknow, India");
    }

    @org.junit.jupiter.api.Test
    void aMisspelledExpectedCtcIsStillYourExpectedSalary() {
        var p = profile();
        p.setExpectedSalary("8LPA");
        var a = new QuestionAnswerer(p, job("ABEX", "Chennai, India")).answer("Exepected - CTC");
        assertThat(a.text()).isEqualTo("8LPA");
    }

    @org.junit.jupiter.api.Test
    void heavyStarsAndComfortableWorkingFromAPlace() {
        var p = profile();
        p.setSkipLocations("bangalore\nbengaluru\nmumbai");
        var q = new QuestionAnswerer(p, job("Hevo Data", "Pune, India"));
        assertThat(q.answer("Expected CTC ✱").text()).isEqualTo(p.getExpectedSalary());
        assertThat(q.answer("Are you comfortable working from Pune (Baner)? ✱").text()).isEqualTo("Yes");
        assertThat(q.answer("Are you okay to work from our Bangalore office?").text()).isEqualTo("No");
    }

    @org.junit.jupiter.api.Test
    void answersWhatFormsAskedThatWentUnanswered() {
        var p = profile();
        p.setExperienceLevel("FRESHER");
        p.setYearsExperience("0");
        p.setCity("Lucknow");
        p.setSkills("java\nspring boot\nreact\nmysql");
        p.setSchool("Babu Banarasi Das University");
        p.setDegree("B.Tech");
        p.setCurrentCompany("Na");
        var q = new QuestionAnswerer(p, job("Acme", "Pune, India"));
        assertThat(q.answer("Total Work Experiance ( Yrs): *").text()).isEqualTo("0");
        assertThat(q.answer("Relevant Experience: *").text()).isEqualTo("0");
        assertThat(q.answer("Current Organization: *").text()).isEqualTo("Fresher (final-year B.Tech student, Babu Banarasi Das University)");
        assertThat(q.answer("Town").text()).isEqualTo("Lucknow");
        assertThat(q.answer("State").text()).isEqualTo("Uttar Pradesh");
        assertThat(q.answer("Do you have strong expertise in Apex (triggers, classes, asynchronous Apex)?").text()).isEqualTo("No");
        assertThat(q.answer("Do you have experience with Lightning Web Components (LWC)?").text()).isEqualTo("No");
        assertThat(q.answer("Do you have hands-on experience with Spring Boot?").text()).isEqualTo("Yes");
        assertThat(q.answer("Which gender do you identify with?").text()).isEqualTo("Prefer not to say");
    }

    @org.junit.jupiter.api.Test
    void officeQuestionWithThePlaceFirst() {
        var p = profile();
        p.setSkipLocations("mumbai");
        var q = new QuestionAnswerer(p, job("Hevo Data", "Bangalore, India"));
        assertThat(q.answer("This is a 5 day work from office from HSR Layout, BLR. Would that be comfortable for you?").text()).isEqualTo("Yes");
        assertThat(q.answer("This role is work from office in Mumbai. Are you okay with it?").text()).isEqualTo("No");
    }

    @org.junit.jupiter.api.Test
    void noticeOrStartDateAndCodingExperience() {
        var p = profile();
        p.setNoticePeriod("Immediate");
        p.setFullTimeStart(null);
        p.setResumeText("Java Full Stack Developer Intern at Adyapan. Built an Employee Management System.");
        var q = new QuestionAnswerer(p, job("Zenara Health", "Remote (India)"));
        assertThat(q.answer("What is your notice period / earliest start date?").text()).isEqualTo("Immediate");
        assertThat(q.answer("Do you have software engineering experience writing, debugging, and maintaining code?").text()).isEqualTo("Yes");
    }
}
