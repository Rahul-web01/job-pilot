package com.jobpilot.profile;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Locale;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.jobpilot.config.JobPilotProperties;

@Service
public class ProfileService {

    private final ProfileRepository repo;
    private final JobPilotProperties props;

    public ProfileService(ProfileRepository repo, JobPilotProperties props) {
        this.repo = repo;
        this.props = props;
    }

    /** The profile, created from application.yml defaults on first use. */
    @Transactional
    public Profile get() {
        return repo.findById(Profile.ID).orElseGet(() -> repo.save(defaults()));
    }

    @Transactional
    public Profile save(Profile form) {
        Profile p = get();
        p.setFirstName(clean(form.getFirstName()));
        p.setLastName(clean(form.getLastName()));
        p.setEmail(clean(form.getEmail()));
        p.setPhone(clean(form.getPhone()));
        p.setCity(clean(form.getCity()));
        p.setLinkedinUrl(clean(form.getLinkedinUrl()));
        p.setGithubUrl(clean(form.getGithubUrl()));
        p.setPortfolioUrl(clean(form.getPortfolioUrl()));
        p.setCurrentCompany(clean(form.getCurrentCompany()));
        p.setYearsExperience(clean(form.getYearsExperience()));
        p.setNoticePeriod(clean(form.getNoticePeriod()));
        p.setExpectedSalary(clean(form.getExpectedSalary()));
        p.setWorkAuthorization(clean(form.getWorkAuthorization()));
        p.setCountry(clean(form.getCountry()));
        p.setSchool(clean(form.getSchool()));
        p.setDegree(clean(form.getDegree()));
        p.setDiscipline(clean(form.getDiscipline()));
        p.setStartYear(clean(form.getStartYear()));
        p.setGradMonth(clean(form.getGradMonth()));
        p.setGradYear(clean(form.getGradYear()));
        p.setCgpa(clean(form.getCgpa()));
        p.setCurrentTitle(clean(form.getCurrentTitle()));
        p.setPrimaryLanguage(clean(form.getPrimaryLanguage()));
        p.setFullTimeStart(clean(form.getFullTimeStart()));
        p.setInternshipAvailable(clean(form.getInternshipAvailable()));
        p.setOnsiteOk(clean(form.getOnsiteOk()));
        p.setNeedsSponsorship(clean(form.getNeedsSponsorship()));
        p.setHowHeard(clean(form.getHowHeard()));
        p.setCodeforcesRating(clean(form.getCodeforcesRating()));
        p.setCodechefRating(clean(form.getCodechefRating()));
        p.setPreferredName(clean(form.getPreferredName()));
        p.setPronouns(clean(form.getPronouns()));
        p.setDateOfBirth(clean(form.getDateOfBirth()));
        p.setNationality(clean(form.getNationality()));
        p.setOpenSourceLinks(form.getOpenSourceLinks() == null ? null : form.getOpenSourceLinks().replace("\r", "").strip());
        p.setCustomAnswers(form.getCustomAnswers() == null ? null : form.getCustomAnswers().replace("\r", "").strip());
        p.setOpenQuestions(String.join("\n", stillOpen(p)));
        p.setOfferDeadlines(clean(form.getOfferDeadlines()));
        p.setTargetTitles(normalizeList(form.getTargetTitles()));
        p.setSkills(normalizeList(form.getSkills()));
        p.setExcludeTitleWords(normalizeList(form.getExcludeTitleWords()));
        p.setLocations(normalizeList(form.getLocations()));
        p.setSkipLocations(normalizeList(form.getSkipLocations()));
        p.setGreenhouseBoards(normalizeSlugs(form.getGreenhouseBoards()));
        p.setLeverCompanies(normalizeSlugs(form.getLeverCompanies()));
        p.setRemotiveSearches(normalizeList(form.getRemotiveSearches()));
        p.setAshbyBoards(normalizeSlugs(form.getAshbyBoards()));
        p.setKekaCompanies(normalizeKeka(form.getKekaCompanies()));
        p.setSmartRecruitersCompanies(normalizeSlugs(form.getSmartRecruitersCompanies()));
        p.setManatalCompanies(normalizeManatal(form.getManatalCompanies()));
        p.setRecruiteeCompanies(normalizeSlugs(form.getRecruiteeCompanies()));
        p.setBreezyCompanies(normalizeSlugs(form.getBreezyCompanies()));
        p.setPinpointCompanies(normalizeSlugs(form.getPinpointCompanies()));
        p.setFocusPlaces(form.getFocusPlaces() == null ? null : form.getFocusPlaces().strip().toLowerCase(java.util.Locale.ROOT));
        p.setBoardSearches(form.getBoardSearches() == null ? null : form.getBoardSearches().strip());
        p.setRipplingCompanies(normalizeSlugs(form.getRipplingCompanies()));
        p.setWorkdaySites(Profile.join(Profile.lines(form.getWorkdaySites()).stream().map(String::strip)
                .map(x -> x.replaceAll("^https?://", "").replace(".myworkdayjobs.com", "").replaceAll("/(en-US|[a-z]{2}-[A-Z]{2})/", "/"))
                .map(x -> x.replaceAll("/job/.*$", "").replaceAll("/+$", "")).filter(x -> x.matches("[a-z0-9-]+\\.wd\\d+/[A-Za-z0-9_-]+")).distinct().toList()));
        p.setAmazonJobs(form.isAmazonJobs());
        p.setSmtpEmail(clean(form.getSmtpEmail()));
        // The password box is always shown empty: keep the saved one unless a new one is typed
        if (form.getSmtpPassword() != null && !form.getSmtpPassword().isBlank()) {
            p.setSmtpPassword(form.getSmtpPassword().replace(" ", ""));
        }
        p.setDailySendLimit(form.getDailySendLimit());
        p.setMaxJobAgeDays(form.getMaxJobAgeDays());
        p.setFresherIncludeUnstated(form.isFresherIncludeUnstated());
        p.setPaidPlaces(normalizeList(form.getPaidPlaces()));
        p.setPaidPlacesMinLpa(form.getPaidPlacesMinLpa());
        p.setOllamaUrl(blankTo(clean(form.getOllamaUrl()), props.ollama().url()));
        p.setOllamaModel(blankTo(clean(form.getOllamaModel()), props.ollama().model()));
        p.setAiWriting(Boolean.TRUE.equals(form.getAiWriting()));
        p.setTailoredResume(Boolean.TRUE.equals(form.getTailoredResume()));
        if (form.getResumeText() != null) {
            p.setResumeText(form.getResumeText().strip());
        }
        return repo.save(p);
    }

    /** Saves the Autopilot tab: experience level and automation switches. */
    @Transactional
    public Profile saveAutopilot(String level, String years, boolean shortlist, Integer minScore, boolean tailor, boolean fill,
            Integer maxPerRun, Integer maxWaiting) {
        Profile p = get();
        p.setExperienceLevel("FRESHER".equals(level) || "EXPERIENCED".equals(level) ? level : null);
        p.setYearsExperience("FRESHER".equals(level) ? "0" : clean(years));
        p.setAutoShortlist(shortlist);
        p.setAutoMinScore(minScore);
        p.setAutoTailor(tailor);
        p.setAutoFill(fill);
        p.setAutoMaxPerRun(maxPerRun);
        p.setAutoMaxWaiting(maxWaiting);
        return repo.save(p);
    }

    /**
     * Adds discovered companies to your lists (board name -> company), skipping ones already there.
     * Returns the ones that were new.
     */
    @Transactional
    public synchronized java.util.List<java.util.Map.Entry<String, String>> addCompanies(java.util.List<java.util.Map.Entry<String, String>> found) {
        Profile p = get();
        java.util.List<java.util.Map.Entry<String, String>> added = new java.util.ArrayList<>();
        for (var f : found) {
            String company = f.getValue();
            switch (f.getKey()) {
                case "GREENHOUSE" -> { if (add(p.getGreenhouseBoards(), company, p::setGreenhouseBoards)) added.add(f); }
                case "LEVER" -> { if (add(p.getLeverCompanies(), company, p::setLeverCompanies)) added.add(f); }
                case "ASHBY" -> { if (add(p.getAshbyBoards(), company, p::setAshbyBoards)) added.add(f); }
                case "MANATAL" -> { if (add(p.getManatalCompanies(), company, p::setManatalCompanies)) added.add(f); }
                case "RECRUITEE" -> { if (add(p.getRecruiteeCompanies(), company, p::setRecruiteeCompanies)) added.add(f); }
                case "BREEZY" -> { if (add(p.getBreezyCompanies(), company, p::setBreezyCompanies)) added.add(f); }
                case "PINPOINT" -> { if (add(p.getPinpointCompanies(), company, p::setPinpointCompanies)) added.add(f); }
                case "RIPPLING" -> { if (add(p.getRipplingCompanies(), company, p::setRipplingCompanies)) added.add(f); }
                case "KEKA" -> { if (add(p.getKekaCompanies(), company, p::setKekaCompanies)) added.add(f); }
                case "SMARTRECRUITERS" -> { if (add(p.getSmartRecruitersCompanies(), company, p::setSmartRecruitersCompanies)) added.add(f); }
                default -> { }
            }
        }
        if (!added.isEmpty()) {
            repo.save(p);
        }
        return added;
    }

    private static boolean add(String list, String company, java.util.function.Consumer<String> set) {
        java.util.List<String> items = new java.util.ArrayList<>(Profile.lines(list));
        if (items.stream().anyMatch(i -> i.equalsIgnoreCase(company))) {
            return false;
        }
        items.add(company);
        set.accept(Profile.join(items));
        return true;
    }

    @Transactional
    public void forgetEmailPassword() {
        Profile p = get();
        p.setSmtpPassword(null);
        repo.save(p);
    }

    /** Stores the uploaded PDF in ./data/uploads and extracts its text. */
    @Transactional
    public Profile uploadResume(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() == null ? "resume" : file.getOriginalFilename();
        String lower = name.toLowerCase(Locale.ROOT);
        byte[] bytes = file.getBytes();
        String text;
        if (lower.endsWith(".pdf")) {
            try (var doc = Loader.loadPDF(bytes)) {
                text = new PDFTextStripper().getText(doc);
            }
        } else if (lower.endsWith(".txt") || lower.endsWith(".md")) {
            text = new String(bytes, java.nio.charset.StandardCharsets.UTF_8);
        } else {
            throw new IllegalArgumentException("Please upload a PDF or .txt resume.");
        }
        Path dir = uploadsDir();
        Files.createDirectories(dir);
        Files.write(dir.resolve(lower.endsWith(".pdf") ? "resume.pdf" : "resume.txt"), bytes);

        Profile p = get();
        p.setResumeFileName(name);
        p.setResumeUploadedAt(Instant.now());
        p.setResumeText(cleanResume(text));
        return repo.save(p);
    }

    private static final java.util.regex.Pattern SPACED = java.util.regex.Pattern.compile("^(?:[A-Z&]{1,2} +){2,}[A-Z&]{1,2}(?: {2,}(?:[A-Z&]{1,2} +)*[A-Z&]{1,2})*$");
    private static final java.util.regex.Pattern SECTION = java.util.regex.Pattern.compile(
            "^(SUMMARY|TECHNICAL SKILLS|SKILLS|EXPERIENCE|WORK EXPERIENCE|PROJECTS|EDUCATION|CERTIFICATIONS|ACHIEVEMENTS|AWARDS)$");

    /**
     * Tidies text pulled from a PDF: letter-spaced headings ("E X P E R I E N C E") become words again, and in
     * Experience/Projects each sentence that starts a new point gets back the "•" the PDF drew as a shape.
     */
    public static String cleanResume(String raw) {
        String[] lines = raw.replace("\r", "").replaceAll("[ \\t]+\\n", "\n").replaceAll("\\n{3,}", "\n\n").strip().split("\n");
        StringBuilder out = new StringBuilder();
        boolean points = false;
        String prev = "";
        for (String line : lines) {
            String l = line.strip();
            if (SPACED.matcher(l).matches()) {
                String joined = java.util.Arrays.stream(l.split(" {2,}")).map(w -> w.replace(" ", ""))
                        .collect(java.util.stream.Collectors.joining(" "));
                l = switch (joined) {
                    case "TECHNICALSKILLS" -> "TECHNICAL SKILLS";
                    case "WORKEXPERIENCE" -> "WORK EXPERIENCE";
                    default -> joined;
                };
            }
            if (SECTION.matcher(l).matches()) {
                points = l.contains("EXPERIENCE") || l.equals("PROJECTS");
            } else if (points && !l.isEmpty() && !l.startsWith("•") && !l.startsWith("-")
                    && (Character.isUpperCase(l.charAt(0)) || Character.isDigit(l.charAt(0))) && !l.contains(" | ") && !l.matches("^(Live|GitHub|Link|Demo):.*")
                    && !l.matches(".*\\b(19|20)\\d\\d\\s*$") && (prev.endsWith(".") || prev.endsWith(")") && !prev.contains(" | ")
                    || prev.contains(" | ") || prev.matches("^(Live|GitHub|Link|Demo):.*") || prev.matches(".*\\b(19|20)\\d\\d\\s*$"))) {
                l = "• " + l;
            }
            out.append(l).append('\n');
            prev = l;
        }
        return out.toString().strip();
    }

    /** The original uploaded resume PDF, if there is one. */
    public Path originalResumePdf() {
        Path pdf = uploadsDir().resolve("resume.pdf");
        return Files.exists(pdf) ? pdf : null;
    }

    /** Your photo for forms that ask for one (uploads/photo.jpg or .png), if you added one. */
    public Path photo() {
        for (String name : new String[] { "photo.jpg", "photo.png" }) {
            Path f = uploadsDir().resolve(name);
            if (Files.exists(f)) {
                return f;
            }
        }
        return null;
    }

    public void savePhoto(MultipartFile file) throws IOException {
        String name = file.getOriginalFilename() == null ? "" : file.getOriginalFilename().toLowerCase(Locale.ROOT);
        String ext = name.endsWith(".png") ? "png" : name.endsWith(".jpg") || name.endsWith(".jpeg") ? "jpg" : null;
        if (ext == null) {
            throw new IllegalArgumentException("Please choose a JPG or PNG photo.");
        }
        if (file.getSize() > 2_000_000) {
            throw new IllegalArgumentException("Please use a photo under 2 MB.");
        }
        Files.createDirectories(uploadsDir());
        Files.deleteIfExists(uploadsDir().resolve("photo.jpg"));
        Files.deleteIfExists(uploadsDir().resolve("photo.png"));
        file.transferTo(uploadsDir().resolve("photo." + ext));
    }

    public Path dataDir() {
        return Path.of(props.dataDir()).toAbsolutePath().normalize();
    }

    private Path uploadsDir() {
        return dataDir().resolve("uploads");
    }

    private Profile defaults() {
        Profile p = new Profile();
        var d = props.profile();
        var s = props.sources();
        p.setTargetTitles(Profile.join(d.targetTitles()));
        p.setSkills(Profile.join(d.skills()));
        p.setExcludeTitleWords(Profile.join(d.excludeTitleWords()));
        p.setLocations(Profile.join(d.locations()));
        p.setGreenhouseBoards(Profile.join(s.greenhouseBoards()));
        p.setLeverCompanies(Profile.join(s.leverCompanies()));
        p.setRemotiveSearches(Profile.join(s.remotiveSearches()));
        p.setAshbyBoards(Profile.join(s.ashbyBoards()));
        p.setKekaCompanies(Profile.join(s.kekaCompanies()));
        p.setSmartRecruitersCompanies(Profile.join(s.smartRecruitersCompanies()));
        p.setManatalCompanies(Profile.join(s.manatalCompanies()));
        p.setOllamaUrl(props.ollama().url());
        p.setOllamaModel(props.ollama().model());
        return p;
    }

    private static String normalizeList(String v) {
        return Profile.join(Profile.lines(v).stream().map(x -> x.toLowerCase(Locale.ROOT)).distinct().toList());
    }

    /** Accepts a slug or a full board URL like https://boards.greenhouse.io/stripe. */
    private static String normalizeSlugs(String v) {
        return Profile.join(Profile.lines(v).stream()
                .map(x -> x.replaceAll("/+$", ""))
                .map(x -> x.contains("/") ? x.substring(x.lastIndexOf('/') + 1) : x)
                .map(x -> x.toLowerCase(Locale.ROOT))
                .filter(x -> x.matches("[a-z0-9_.-]+"))
                .distinct().toList());
    }

    /** Accepts "supersourcing" or a link like https://www.careers-page.com/supersourcing/job/QW86X5V6 and keeps "supersourcing". */
    static String normalizeManatal(String v) {
        return Profile.join(Profile.lines(v).stream()
                .map(x -> x.toLowerCase(Locale.ROOT).replaceAll("^https?://", "").replaceAll("^(www\\.)?careers-page\\.com/", ""))
                .map(x -> x.replaceAll("/.*$", ""))
                .filter(x -> x.matches("[a-z0-9_-]+"))
                .distinct().toList());
    }

    /** Accepts "loop" or a link like https://loop.keka.com/careers/ and keeps "loop". */
    static String normalizeKeka(String v) {
        return Profile.join(Profile.lines(v).stream()
                .map(x -> x.toLowerCase(Locale.ROOT).replaceAll("^https?://", ""))
                .map(x -> x.contains(".keka.com") ? x.substring(0, x.indexOf(".keka.com")) : x.replaceAll("/.*$", ""))
                .filter(x -> x.matches("[a-z0-9_-]+"))
                .distinct().toList());
    }

    private static String clean(String v) {
        return v == null ? null : v.strip();
    }

    private static String blankTo(String v, String fallback) {
        return v == null || v.isBlank() ? fallback : v;
    }

    /** Adds questions a form asked that nothing in your profile answers (each once). */
    @Transactional
    public void addOpenQuestions(java.util.Collection<String> questions) {
        Profile p = get();
        java.util.LinkedHashSet<String> all = new java.util.LinkedHashSet<>(Profile.lines(p.getOpenQuestions()));
        java.util.Set<String> seen = new java.util.HashSet<>();
        all.forEach(q -> seen.add(q.toLowerCase()));
        for (String q : questions) {
            String c = q == null ? "" : q.replaceAll("[*\\s]+", " ").replaceAll("[:?\\s]+$", "").strip();
            if (c.length() > 150) c = c.substring(0, 150);
            if (c.length() >= 3 && seen.add(c.toLowerCase())) all.add(c);
        }
        p.setOpenQuestions(String.join("\n", all.stream().limit(150).toList()));
        p.setOpenQuestions(String.join("\n", stillOpen(p)));
        repo.save(p);
    }

    /** Open questions that none of your own answers ("words = answer") covers yet. */
    static java.util.List<String> stillOpen(Profile p) {
        java.util.List<String[]> keys = new java.util.ArrayList<>();
        for (String line : Profile.lines(p.getCustomAnswers())) {
            int eq = line.indexOf('=');
            if (eq > 0 && !line.substring(eq + 1).isBlank()) keys.add(line.substring(0, eq).toLowerCase().strip().split("\\s+"));
        }
        return Profile.lines(p.getOpenQuestions()).stream().filter(q -> {
            String l = q.toLowerCase();
            return keys.stream().noneMatch(k -> java.util.Arrays.stream(k).allMatch(l::contains));
        }).toList();
    }
}
