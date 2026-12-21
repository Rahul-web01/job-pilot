package com.jobpilot.profile;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Lob;
import jakarta.persistence.Table;

/**
 * The one user of this copy of JobPilot: their details, niche and resume.
 * Everything here is edited on the Profile tab and stays on this computer (./data).
 */
@Entity
@Table(name = "profile")
public class Profile {

    public static final long ID = 1L;

    @Id
    private Long id = ID;

    // ---- Personal details used to fill application forms ----
    private String firstName;
    private String lastName;
    private String email;
    private String phone;
    private String city;
    private String linkedinUrl;
    private String githubUrl;
    private String portfolioUrl;
    private String currentCompany;
    private String yearsExperience;
    private String noticePeriod;
    private String expectedSalary;
    private String workAuthorization;

    // ---- Answers to common application questions (Profile tab → Application answers) ----
    private String country;
    private String school;
    private String degree;
    private String discipline;
    private String startYear;
    private String gradMonth;
    private String gradYear;
    private String cgpa;
    private String currentTitle;
    @Column(length = 500)
    private String primaryLanguage;
    @Column(length = 4000)
    private String openSourceLinks;
    private String fullTimeStart;
    private String internshipAvailable;
    private String onsiteOk;
    private String needsSponsorship;
    @Column(length = 1000)
    private String offerDeadlines;
    private String howHeard;
    private String codeforcesRating;
    private String codechefRating;
    private String preferredName;
    private String pronouns;
    /** Optional; only used when a form requires it. Kept as YYYY-MM-DD. */
    private String dateOfBirth;
    private String nationality;
    @Column(length = 4000)
    private String customAnswers;
    /** Form questions the extension couldn't answer, one per line, for you to answer once. */
    @Column(length = 8000)
    private String openQuestions;

    // ---- Experience level and Autopilot (Autopilot tab) ----
    /** FRESHER or EXPERIENCED; empty = not set (no experience filtering). */
    private String experienceLevel;
    private Boolean autoShortlist;
    private Integer autoMinScore;
    private Boolean autoTailor;
    private Boolean autoFill;
    private Integer autoMaxPerRun;
    private Integer autoMaxWaiting;

    // ---- Niche and filters (one item per line) ----
    @Column(length = 4000) private String targetTitles;
    @Column(length = 4000) private String skills;
    @Column(length = 4000) private String excludeTitleWords;
    /** Places you don't want to work: jobs only there are skipped. */
    @Column(length = 2000) private String skipLocations;
    @Column(length = 4000) private String locations;

    // ---- Where to search ----
    @Column(length = 4000) private String greenhouseBoards;
    @Column(length = 4000) private String leverCompanies;
    @Column(length = 4000) private String remotiveSearches;
    @Column(length = 4000) private String ashbyBoards;
    @Column(length = 4000) private String kekaCompanies;
    @Column(length = 4000) private String smartRecruitersCompanies;
    @Column(length = 4000) private String manatalCompanies;
    @Column(length = 4000) private String recruiteeCompanies;
    @Column(length = 4000) private String breezyCompanies;
    @Column(length = 4000) private String pinpointCompanies;
    @Column(length = 2000) private String boardSearches;
    @Column(length = 1000) private String focusPlaces;
    @Column(length = 4000) private String ripplingCompanies;
    @Column(length = 4000) private String workdaySites;
    private Boolean amazonJobs;

    // ---- Resume ----
    private String resumeFileName;
    private Instant resumeUploadedAt;

    @Lob
    @Column(columnDefinition = "CLOB")
    private String resumeText;

    // ---- Sending outreach emails (your own Gmail) ----
    private String smtpEmail;
    /** Gmail App Password. Stored only in ./data on this computer. */
    private String smtpPassword;
    private Integer dailySendLimit;
    /** Only jobs posted within this many days are kept and applied to. */
    private Integer maxJobAgeDays;
    /** A fresher also gets jobs whose post says nothing about experience (still never 2+ years or senior). */
    private Boolean fresherIncludeUnstated;
    /** Places you skip that are fine after all when a job states at least {@link #paidPlacesMinLpa} LPA. */
    @Column(length = 1000) private String paidPlaces;
    private Integer paidPlacesMinLpa;

    // ---- Free local AI (Ollama) ----
    private String ollamaUrl;
    private String ollamaModel;
    /** True: the local AI writes the summary and cover letter (minutes per job). False/empty: built instantly from your resume. */
    private Boolean aiWriting;
    /** True/empty: each job gets a resume PDF built for it (tailored summary, its skills first, best projects first). False: your own PDF. */
    private Boolean tailoredResume;

    /** Splits a one-per-line (or comma separated) field into trimmed, non-empty items. */
    public static List<String> lines(String value) {
        if (value == null) {
            return List.of();
        }
        return Arrays.stream(value.split("[\\n,]"))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .toList();
    }

    public static String join(List<String> items) {
        return items == null ? "" : String.join("\n", items);
    }

    public String getFullName() {
        return ((firstName == null ? "" : firstName) + " " + (lastName == null ? "" : lastName)).trim();
    }

    public boolean canSendEmail() {
        return notBlank(smtpEmail) && notBlank(smtpPassword);
    }

    /** 45 days unless you choose otherwise (7 to 365). */
    public int getPaidPlacesMinLpaOrDefault() {
        return paidPlacesMinLpa == null || paidPlacesMinLpa < 1 ? 15 : paidPlacesMinLpa;
    }

    public int getMaxJobAgeDaysOrDefault() {
        return maxJobAgeDays == null || maxJobAgeDays < 1 ? 45 : Math.max(7, Math.min(maxJobAgeDays, 365));
    }

    /** True when the job's posting date is known and older than your limit. Unknown dates are not judged. */
    public boolean tooOld(java.time.Instant postedAt) {
        return postedAt != null && postedAt.isBefore(java.time.Instant.now().minus(java.time.Duration.ofDays(getMaxJobAgeDaysOrDefault())));
    }

    public int getDailySendLimitOrDefault() {
        return dailySendLimit == null || dailySendLimit < 1 ? 20 : Math.min(dailySendLimit, 300);
    }

    public boolean hasResume() {
        return resumeText != null && !resumeText.isBlank();
    }

    public boolean hasContactDetails() {
        return notBlank(firstName) && notBlank(email);
    }

    private static boolean notBlank(String s) {
        return s != null && !s.isBlank();
    }

    public Long getId() { return id; }
    public String getFirstName() { return firstName; }
    public void setFirstName(String v) { this.firstName = v; }
    public String getLastName() { return lastName; }
    public void setLastName(String v) { this.lastName = v; }
    public String getEmail() { return email; }
    public void setEmail(String v) { this.email = v; }
    public String getPhone() { return phone; }
    public void setPhone(String v) { this.phone = v; }
    public String getCity() { return city; }
    public void setCity(String v) { this.city = v; }
    public String getLinkedinUrl() { return linkedinUrl; }
    public void setLinkedinUrl(String v) { this.linkedinUrl = v; }
    public String getGithubUrl() { return githubUrl; }
    public void setGithubUrl(String v) { this.githubUrl = v; }
    public String getPortfolioUrl() { return portfolioUrl; }
    public void setPortfolioUrl(String v) { this.portfolioUrl = v; }
    public String getCurrentCompany() { return currentCompany; }
    public void setCurrentCompany(String v) { this.currentCompany = v; }
    public String getYearsExperience() { return yearsExperience; }
    public void setYearsExperience(String v) { this.yearsExperience = v; }
    public String getNoticePeriod() { return noticePeriod; }
    public void setNoticePeriod(String v) { this.noticePeriod = v; }
    public String getExpectedSalary() { return expectedSalary; }
    public void setExpectedSalary(String v) { this.expectedSalary = v; }
    public String getWorkAuthorization() { return workAuthorization; }
    public void setWorkAuthorization(String v) { this.workAuthorization = v; }
    public String getCountry() { return country; }
    public void setCountry(String v) { this.country = v; }
    public String getSchool() { return school; }
    public void setSchool(String v) { this.school = v; }
    public String getDegree() { return degree; }
    public void setDegree(String v) { this.degree = v; }
    public String getDiscipline() { return discipline; }
    public void setDiscipline(String v) { this.discipline = v; }
    public String getStartYear() { return startYear; }
    public void setStartYear(String v) { this.startYear = v; }
    public String getGradMonth() { return gradMonth; }
    public void setGradMonth(String v) { this.gradMonth = v; }
    public String getGradYear() { return gradYear; }
    public void setGradYear(String v) { this.gradYear = v; }
    public String getCgpa() { return cgpa; }
    public void setCgpa(String v) { this.cgpa = v; }
    public String getCurrentTitle() { return currentTitle; }
    public void setCurrentTitle(String v) { this.currentTitle = v; }
    public String getPrimaryLanguage() { return primaryLanguage; }
    public void setPrimaryLanguage(String v) { this.primaryLanguage = v; }
    public String getOpenSourceLinks() { return openSourceLinks; }
    public void setOpenSourceLinks(String v) { this.openSourceLinks = v; }
    public String getFullTimeStart() { return fullTimeStart; }
    public void setFullTimeStart(String v) { this.fullTimeStart = v; }
    public String getInternshipAvailable() { return internshipAvailable; }
    public void setInternshipAvailable(String v) { this.internshipAvailable = v; }
    public String getOnsiteOk() { return onsiteOk; }
    public void setOnsiteOk(String v) { this.onsiteOk = v; }
    public String getNeedsSponsorship() { return needsSponsorship; }
    public void setNeedsSponsorship(String v) { this.needsSponsorship = v; }
    public String getOfferDeadlines() { return offerDeadlines; }
    public void setOfferDeadlines(String v) { this.offerDeadlines = v; }
    public String getHowHeard() { return howHeard; }
    public void setHowHeard(String v) { this.howHeard = v; }
    public String getCodeforcesRating() { return codeforcesRating; }
    public void setCodeforcesRating(String v) { this.codeforcesRating = v; }
    public String getCodechefRating() { return codechefRating; }
    public void setCodechefRating(String v) { this.codechefRating = v; }
    public String getPreferredName() { return preferredName; }
    public void setPreferredName(String v) { this.preferredName = v; }
    public String getPronouns() { return pronouns; }
    public void setPronouns(String v) { this.pronouns = v; }
    public String getDateOfBirth() { return dateOfBirth; }
    public void setDateOfBirth(String v) { this.dateOfBirth = v; }
    public String getNationality() { return nationality; }
    public void setNationality(String v) { this.nationality = v; }
    public String getOpenQuestions() { return openQuestions; }
    public void setOpenQuestions(String v) { this.openQuestions = v; }
    public boolean isTailoredResume() { return !Boolean.FALSE.equals(tailoredResume); }
    public Boolean getTailoredResume() { return tailoredResume; }
    public void setTailoredResume(Boolean v) { this.tailoredResume = v; }
    public boolean isAiWriting() { return Boolean.TRUE.equals(aiWriting); }
    public Boolean getAiWriting() { return aiWriting; }
    public void setAiWriting(Boolean v) { this.aiWriting = v; }
    public String getCustomAnswers() { return customAnswers; }
    public void setCustomAnswers(String v) { this.customAnswers = v; }
    public String getExperienceLevel() { return experienceLevel; }
    public void setExperienceLevel(String v) { this.experienceLevel = v; }
    public boolean isAutoShortlist() { return Boolean.TRUE.equals(autoShortlist); }
    public void setAutoShortlist(Boolean v) { this.autoShortlist = v; }
    public int getAutoMinScore() { return autoMinScore == null ? 70 : Math.max(0, Math.min(100, autoMinScore)); }
    public void setAutoMinScore(Integer v) { this.autoMinScore = v; }
    public boolean isAutoTailor() { return Boolean.TRUE.equals(autoTailor); }
    public void setAutoTailor(Boolean v) { this.autoTailor = v; }
    public boolean isAutoFill() { return Boolean.TRUE.equals(autoFill); }
    public void setAutoFill(Boolean v) { this.autoFill = v; }
    /** Most jobs Autopilot takes on per run (tailoring takes ~2-3 minutes each). */
    public int getAutoMaxPerRun() { return autoMaxPerRun == null ? 5 : Math.max(1, Math.min(30, autoMaxPerRun)); }
    public void setAutoMaxPerRun(Integer v) { this.autoMaxPerRun = v; }
    /** Most filled-in forms left open waiting for your Submit, so Chrome windows don't pile up. */
    public int getAutoMaxWaiting() { return autoMaxWaiting == null ? 5 : Math.max(1, Math.min(20, autoMaxWaiting)); }
    public void setAutoMaxWaiting(Integer v) { this.autoMaxWaiting = v; }
    public String getTargetTitles() { return targetTitles; }
    public void setTargetTitles(String v) { this.targetTitles = v; }
    public String getSkills() { return skills; }
    public void setSkills(String v) { this.skills = v; }
    public String getExcludeTitleWords() { return excludeTitleWords; }
    public void setExcludeTitleWords(String v) { this.excludeTitleWords = v; }
    public String getSkipLocations() { return skipLocations; }
    public void setSkipLocations(String v) { this.skipLocations = v; }
    public String getLocations() { return locations; }
    public void setLocations(String v) { this.locations = v; }
    public String getGreenhouseBoards() { return greenhouseBoards; }
    public void setGreenhouseBoards(String v) { this.greenhouseBoards = v; }
    public String getLeverCompanies() { return leverCompanies; }
    public void setLeverCompanies(String v) { this.leverCompanies = v; }
    public String getRemotiveSearches() { return remotiveSearches; }
    public void setRemotiveSearches(String v) { this.remotiveSearches = v; }
    public String getAshbyBoards() { return ashbyBoards; }
    public void setAshbyBoards(String v) { this.ashbyBoards = v; }
    public String getKekaCompanies() { return kekaCompanies; }
    public void setKekaCompanies(String v) { this.kekaCompanies = v; }
    public String getSmartRecruitersCompanies() { return smartRecruitersCompanies; }
    public void setSmartRecruitersCompanies(String v) { this.smartRecruitersCompanies = v; }
    public String getManatalCompanies() { return manatalCompanies; }
    public void setManatalCompanies(String v) { this.manatalCompanies = v; }
    public String getRecruiteeCompanies() { return recruiteeCompanies; }
    public void setRecruiteeCompanies(String v) { this.recruiteeCompanies = v; }
    public String getBreezyCompanies() { return breezyCompanies; }
    public void setBreezyCompanies(String v) { this.breezyCompanies = v; }
    public String getBoardSearches() { return boardSearches; }
    public String getFocusPlaces() { return focusPlaces; }
    public void setFocusPlaces(String v) { this.focusPlaces = v; }
    public void setBoardSearches(String v) { this.boardSearches = v; }
    public String getPinpointCompanies() { return pinpointCompanies; }
    public void setPinpointCompanies(String v) { this.pinpointCompanies = v; }
    public String getRipplingCompanies() { return ripplingCompanies; }
    public void setRipplingCompanies(String v) { this.ripplingCompanies = v; }
    public String getWorkdaySites() { return workdaySites; }
    public void setWorkdaySites(String v) { this.workdaySites = v; }
    public boolean isAmazonJobs() { return Boolean.TRUE.equals(amazonJobs); }
    public Boolean getAmazonJobs() { return amazonJobs; }
    public void setAmazonJobs(Boolean v) { this.amazonJobs = v; }
    public String getResumeFileName() { return resumeFileName; }
    public void setResumeFileName(String v) { this.resumeFileName = v; }
    public Instant getResumeUploadedAt() { return resumeUploadedAt; }
    public void setResumeUploadedAt(Instant v) { this.resumeUploadedAt = v; }
    public String getResumeText() { return resumeText; }
    public void setResumeText(String v) { this.resumeText = v; }
    public String getSmtpEmail() { return smtpEmail; }
    public void setSmtpEmail(String v) { this.smtpEmail = v; }
    public String getSmtpPassword() { return smtpPassword; }
    public void setSmtpPassword(String v) { this.smtpPassword = v; }
    public Integer getDailySendLimit() { return dailySendLimit; }
    public void setDailySendLimit(Integer v) { this.dailySendLimit = v; }
    public Integer getMaxJobAgeDays() { return maxJobAgeDays; }
    public boolean isFresherIncludeUnstated() { return Boolean.TRUE.equals(fresherIncludeUnstated); }
    public Boolean getFresherIncludeUnstated() { return fresherIncludeUnstated; }
    public void setFresherIncludeUnstated(Boolean v) { this.fresherIncludeUnstated = v; }
    public String getPaidPlaces() { return paidPlaces; }
    public void setPaidPlaces(String v) { this.paidPlaces = v; }
    public Integer getPaidPlacesMinLpa() { return paidPlacesMinLpa; }
    public void setPaidPlacesMinLpa(Integer v) { this.paidPlacesMinLpa = v; }
    public void setMaxJobAgeDays(Integer v) { this.maxJobAgeDays = v; }
    public String getOllamaUrl() { return ollamaUrl; }
    public void setOllamaUrl(String v) { this.ollamaUrl = v; }
    public String getOllamaModel() { return ollamaModel; }
    public void setOllamaModel(String v) { this.ollamaModel = v; }
}
