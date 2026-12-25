package com.jobpilot.search;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.jobpilot.profile.Profile;
import com.jobpilot.source.JobPosting;

/**
 * Free keyword matcher. Score 0-100:
 * title match 30 + your skills found in the description up to 50 + preferred location 20,
 * then adjusted for your experience level (Autopilot tab): a fresher gets entry-level roles boosted
 * and senior roles dropped; an experienced person gets roles that fit their years.
 */
@Component
public class JobMatcher {

    public record Match(boolean keep, int score, List<String> matchedSkills) {
    }

    /** Titles above entry level. */
    static final Pattern SENIOR = Pattern.compile("\\b(senior|sr\\.?|staff|principal|lead|manager|director|head of|architect|vp|"
            + "chief|distinguished)\\b|\\b(engineer|developer|sde|swe)\\s*-?\\s*(ii|iii|iv|v|2|3|4|5)\\b|\\bintermediate\\b|"
            + "mid[- ]?level|\\b[lL][4-8]\\b", Pattern.CASE_INSENSITIVE);
    /** Titles meant for students and new graduates. */
    static final Pattern STUDENT = Pattern.compile("\\b(intern|internship|new grad|graduate|campus|university|trainee|apprentice|"
            + "fresher|early career|co-?op)\\b", Pattern.CASE_INSENSITIVE);
    /** Other entry-level titles. */
    static final Pattern JUNIOR = Pattern.compile("\\b(junior|jr\\.?|entry[- ]level|associate)\\b|\\b(engineer|developer|sde|swe)"
            + "\\s*-?\\s*(i|1)\\b", Pattern.CASE_INSENSITIVE);
    /** "3+ years of experience", "2-4 yrs experience", "1.5 Years – 3 Years in Java", "minimum 5 years in backend…". */
    private static final Pattern YEARS = Pattern.compile("(?<![\\d.])(\\d{1,2})(?:\\.\\d+)?\\s*\\+?\\s*"
            + "(?:(?:years?|yrs?)?\\s*(?:-|–|to)\\s*\\d{1,2}(?:\\.\\d+)?\\s*)?\\+?\\s*(?:years?|yrs?)"
            + "\\b([^.\\n]{0,60})", Pattern.CASE_INSENSITIVE);
    /** "Experience: 8+ Yrs", "Exp - 5 to 8 years", "Experience required: minimum 3 years", "(6 to 10 Years)" in a title. */
    private static final Pattern YEARS_AFTER_WORD = Pattern.compile("\\b(?:experience|exp)\\b\\W{0,25}(?:(?:required|needed|level|range)\\W{0,5})?"
            + "(?:(?:minimum|min\\.?|at least|atleast|of)\\s*)?(\\d{1,2})(?:\\.\\d+)?\\s*\\+?\\s*(?:(?:years?|yrs?)?\\s*(?:-|–|to)\\s*\\d{1,2}\\s*)?\\+?\\s*(?:years?|yrs?)\\b",
            Pattern.CASE_INSENSITIVE);
    /** Years in a title: "Java Developer - 6 to 10 Years", "Full Stack (5+ yrs)". */
    private static final Pattern YEARS_IN_TITLE = Pattern.compile("(?<![\\d.])(\\d{1,2})(?:\\.\\d+)?\\s*\\+?\\s*(?:(?:years?|yrs?)?\\s*(?:-|–|to)\\s*\\d{1,2}\\s*)?\\+?\\s*(?:years?|yrs?)\\b",
            Pattern.CASE_INSENSITIVE);

    /** Stacks and levels that aren't yours: never saved. */
    static final Pattern NOT_YOUR_STACK = Pattern.compile(
            "\\.net\\b|dotnet|c#|\\bphp\\b|laravel|magento|wordpress|abap|\\bsap\\b|salesforce|golang|statistical programmer|clinical",
            Pattern.CASE_INSENSITIVE);
    /** Levels far above a fresher's. */
    static final Pattern ABOVE_FRESHER = Pattern.compile("\\bsenior\\b|\\bsr\\.?\\s|\\blead\\b|architect|manager|principal|\\bstaff\\b|\\bhead of\\b|director",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern INDIA_PLACE = Pattern.compile(
            "\\bindia\\b|bengaluru|bangalore|hyderabad|pune|gurgaon|gurugram|noida|mumbai|chennai|delhi|kochi|cochin|ahmedabad|jaipur|kolkata|indore|chandigarh|mohali|coimbatore|trivandrum|thiruvananthapuram|mysore|mysuru|nagpur|bhubaneswar|visakhapatnam|vizag|lucknow|thane|goa|vadodara|surat|hosur|bhopal|nashik|\\bncr\\b",
            Pattern.CASE_INSENSITIVE);

    /** A job in India, or remote without being limited to another country. Unknown places count as fine. */
    public static boolean inIndiaOrOpenRemote(String location, List<String> preferred) {
        if (location == null || location.isBlank()) return true;
        if (INDIA_PLACE.matcher(location).find()) return true;
        String l = location.toLowerCase(Locale.ROOT);
        if (l.contains("remote") || l.contains("anywhere") || l.contains("worldwide") || l.contains("global")) {
            return locationMatches(location, List.of("remote"));
        }
        return false;
    }

    public Match evaluate(JobPosting p, Profile profile) {
        List<String> titles = Profile.lines(profile.getTargetTitles());
        List<String> skills = Profile.lines(profile.getSkills());
        List<String> exclude = Profile.lines(profile.getExcludeTitleWords());
        List<String> locations = Profile.lines(profile.getLocations());
        List<String> skipPlaces = Profile.lines(profile.getSkipLocations());

        String title = lower(p.title());
        if (title.isEmpty() || !titleMatches(title, titles) || containsAny(title, exclude)
                || (onlyInSkippedPlaces(p.location(), skipPlaces, locations) && !paidEnoughThere(p.location(), p.title() + "\n" + p.description(), profile))) {
            return new Match(false, 0, List.of());
        }
        if (NOT_YOUR_STACK.matcher(title).find() || ("FRESHER".equals(profile.getExperienceLevel()) && ABOVE_FRESHER.matcher(title).find())
                || !inIndiaOrOpenRemote(p.location(), locations)) {
            return new Match(false, 0, List.of()); // another stack, or a job you can't take from India
        }
        if (unpaidInternship(p.title(), p.description())) {
            return new Match(false, 0, List.of()); // you want paid internships only
        }

        String text = title + "\n" + lower(p.description());
        List<String> matched = new ArrayList<>();
        for (String skill : skills) {
            if (skillMentioned(text, lower(skill))) {
                matched.add(skill);
            }
        }

        int skillScore = skills.isEmpty() ? 0
                // having ~60% of your skills in the description already counts as a full match
                : (int) Math.round(Math.min(1.0, matched.size() / (skills.size() * 0.6)) * 50);
        int locationScore = locationMatches(p.location(), locations) ? 20 : 0;
        int score = 30 + skillScore + locationScore;
        // the places you most want (e.g. Hyderabad): ahead of everything else, so they're tailored and applied to first
        List<String> focus = Profile.lines(profile.getFocusPlaces());
        if (!focus.isEmpty() && p.location() != null && locationMatches(p.location(), focus)) {
            score += 15;
        }

        Integer fit = experienceFit(p.title(), p.description(), profile);
        if (fit == null) {
            return new Match(false, 0, List.of());
        }
        return new Match(true, Math.max(0, Math.min(100, score + fit)), matched);
    }

    /**
     * Score change for your experience level, or null if the job doesn't fit it at all.
     * Without a level set, nothing changes.
     */
    public static Integer experienceFit(String title, String description, Profile profile) {
        String level = profile.getExperienceLevel();
        if (level == null || level.isBlank()) {
            return 0;
        }
        double years = parseYears(profile.getYearsExperience());
        Integer required = yearsRequired(title, description);
        boolean senior = SENIOR.matcher(nz(title)).find();
        boolean student = STUDENT.matcher(nz(title)).find();
        boolean junior = JUNIOR.matcher(nz(title)).find();

        if ("FRESHER".equals(level)) {
            // only jobs meant for freshers: an entry-level title or an explicit 0-1 year requirement,
            // and nothing asking for 2+ years. A plain "Java Developer" that doesn't say is usually for experienced people.
            if (senior || (required != null && required >= 2)) {
                return null;
            }
            // a range like Naukri's "0 - 5 years" starts at 0 but is meant for experienced people: fresher only when it
            // tops out at 2 years (3 when the title itself says fresher / entry level / trainee / intern)
            Integer upTo = yearsRangeTop(title, description);
            if (upTo != null && upTo > ((student || junior) ? 3 : 2)) {
                return null;
            }
            if (student || junior) {
                return 25;
            }
            if (required != null) {
                return 10;
            }
            return profile.isFresherIncludeUnstated() ? Integer.valueOf(0) : null;
        }
        // Experienced
        if (student) {
            return null;
        }
        if (required != null && required > years + 2) {
            return null;
        }
        if (senior && years < 3) {
            return null;
        }
        int fit = 0;
        if (required != null && required <= years) {
            fit += 10;
        }
        if (junior && years >= 3) {
            fit -= 15;
        }
        return fit;
    }

    private static final Pattern YEARS_RANGE = Pattern.compile("(?<![\\d.])(\\d{1,2})\\s*(?:years?|yrs?)?\\s*(?:-|–|to)\\s*(\\d{1,2})\\s*\\+?\\s*(?:years?|yrs?)\\b([^.\\n]{0,40})",
            Pattern.CASE_INSENSITIVE);

    /** The top of the smallest experience range a job gives ("0 - 5 years" → 5), or null if it gives none. */
    public static Integer yearsRangeTop(String title, String description) {
        Integer best = null;
        for (String text : new String[] { title, description }) {
            if (text == null) {
                continue;
            }
            Matcher m = YEARS_RANGE.matcher(text);
            while (m.find()) {
                int from = Integer.parseInt(m.group(1));
                int to = Integer.parseInt(m.group(2));
                String before = text.substring(Math.max(0, m.start() - 30), m.start()).toLowerCase(Locale.ROOT);
                String after = m.group(3).toLowerCase(Locale.ROOT);
                boolean aboutExperience = text == title || before.contains("experience") || before.contains("exp")
                        || after.contains("experience") || after.matches("\\s*(of|in|work|relevant|industry).*");
                if (!aboutExperience || to < from || to > 30) {
                    continue;
                }
                if (best == null || to < best) {
                    best = to;
                }
            }
        }
        return best;
    }

    /** The experience a job asks for: from its title first ("6 to 10 Years"), else its description. */
    public static Integer yearsRequired(String title, String description) {
        if (title != null) {
            Matcher t = YEARS_IN_TITLE.matcher(title);
            if (t.find()) {
                return Integer.parseInt(t.group(1));
            }
        }
        return yearsRequired(description);
    }

    /** The smallest "N years … experience" / "Experience: N years" the description asks for, or null if it doesn't say. */
    static Integer yearsRequired(String description) {
        if (description == null) {
            return null;
        }
        Integer min = null;
        Matcher e = YEARS_AFTER_WORD.matcher(description);
        while (e.find()) {
            int n = Integer.parseInt(e.group(1));
            if (n <= 20 && (min == null || n < min)) {
                min = n;
            }
        }
        Matcher m = YEARS.matcher(description);
        while (m.find()) {
            String after = m.group(2).toLowerCase(Locale.ROOT);
            if (!after.contains("experience") && !after.matches("\\s*(in|of|working|building|developing|with|as|hands-on).*")) {
                continue;
            }
            int n = Integer.parseInt(m.group(1));
            if (n <= 20 && (min == null || n < min)) {
                min = n;
            }
        }
        return min;
    }

    static double parseYears(String s) {
        if (s == null) {
            return 0;
        }
        String digits = s.replaceAll("[^0-9.]", "");
        try {
            return digits.isEmpty() ? 0 : Double.parseDouble(digits);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Places outside India that "Remote - …" jobs are often limited to. */
    private static final Pattern FOREIGN = Pattern.compile("\\b(usa|us|u\\.s\\.|united states|uk|united kingdom|canada|europe|eu|emea|"
            + "americas?|amer|latam|north america|germany|ireland|netherlands|spain|france|poland|portugal|romania|singapore|"
            + "australia|japan|brazil|mexico|macedonia|israel|uae|dubai|vietnam|philippines|hong kong|korea|south korea|china|taiwan|"
            + "malaysia|thailand|indonesia|austria|sweden|norway|denmark|finland|switzerland|belgium|italy|czech|hungary|ukraine|"
            + "turkey|egypt|nigeria|kenya|south africa|pakistan|bangladesh|sri lanka|nepal|new zealand|argentina|colombia|chile|peru|"
            + "saudi|qatar|kuwait|bahrain|oman|estonia|lithuania|latvia|greece|serbia|croatia|bulgaria|slovakia|slovenia|cyprus|malta|"
            + "luxembourg|iceland|morocco|tunisia|ghana|uganda|tanzania|ethiopia|cambodia|myanmar|mongolia|kazakhstan|georgia|armenia)\\b",
            Pattern.CASE_INSENSITIVE);

    /**
     * True if the job is somewhere you want to work. "Remote" only counts when the job doesn't limit it to another
     * country, so "Remote - USA" is not a match for someone in India who listed "remote".
     */
    public static boolean locationMatches(String location, List<String> preferred) {
        String loc = lower(location);
        boolean other = false;
        for (String want : preferred) {
            String w = lower(want).strip();
            if (w.isEmpty() || !containsWord(loc, w)) {
                continue;
            }
            if (!w.equals("remote") && !w.equals("anywhere")) {
                return true; // a real place you listed
            }
            other = true;
        }
        // "Remote (Bangladesh, India, Philippines)" names India: fine; "Vietnam; Remote" doesn't
        return other && (!FOREIGN.matcher(loc).find() || containsWord(loc, "india"));
    }

    /** True if the title is one you're looking for and has none of your words to skip (used to fetch fewer details). */
    public static boolean titleWanted(String title, List<String> targets, List<String> exclude) {
        String t = lower(title);
        return !t.isEmpty() && titleMatches(t, targets) && !containsAny(t, exclude);
    }

    /**
     * True if the job is only in places you said to skip, e.g. "Bengaluru, India" when you skip Bangalore.
     * A job that also lists a place you want ("Bengaluru, India; Pune, India") is kept.
     */
    /** "Unpaid", "no stipend", "stipend: nil" in an internship. */
    static final Pattern UNPAID = Pattern.compile("\\bunpaid\\b|\\bno stipend\\b|without (any )?stipend|stipend\\s*[:\\-]?\\s*(nil|none|not provided|na\\b|0\\b)|"
            + "\\bvolunteer(ing)? (role|position|internship)\\b|performance[- ]based stipend only", Pattern.CASE_INSENSITIVE);

    public static boolean unpaidInternship(String title, String description) {
        return STUDENT.matcher(nz(title)).find() && UNPAID.matcher(nz(title) + "\n" + nz(description)).find();
    }

    /** True when a job in a place you skip is in one you allow for high pay, and states at least that much. */
    public static boolean paidEnoughThere(String location, String text, Profile profile) {
        List<String> paidPlaces = Profile.lines(profile.getPaidPlaces());
        if (paidPlaces.isEmpty() || !containsAny(lower(location), paidPlaces)) {
            return false;
        }
        Double lpa = payLpa(text);
        return lpa != null && lpa >= profile.getPaidPlacesMinLpaOrDefault();
    }

    private static final Pattern LPA_RANGE = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*(?:-|–|to)\\s*(\\d+(?:\\.\\d+)?)\\s*(?:lpa|l\\.p\\.a|lakhs?|lacs?|l)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern LPA_ONE = Pattern.compile("(\\d+(?:\\.\\d+)?)\\s*\\+?\\s*(?:lpa|l\\.p\\.a|lakhs? per annum|lakhs?|lacs?)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern RUPEES = Pattern.compile("(?:₹|rs\\.?|inr)\\s*(\\d[\\d,]{4,}(?:\\.\\d+)?)\\s*(?:-|–|to)?\\s*(?:(?:₹|rs\\.?|inr)\\s*)?(\\d[\\d,]{4,})?", Pattern.CASE_INSENSITIVE);
    private static final Pattern RUPEES_M = Pattern.compile("(?:₹|inr)\\s*(\\d+(?:\\.\\d+)?)\\s*m\\b(?:\\s*(?:-|–|to)\\s*(?:₹|inr)?\\s*(\\d+(?:\\.\\d+)?)\\s*m\\b)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern MONTHLY = Pattern.compile("(?:₹|rs\\.?|inr)?\\s*(\\d[\\d,]{3,})\\s*(?:/|per)\\s*(?:month|mo)\\b|(\\d+(?:\\.\\d+)?)\\s*k\\s*(?:/|per)\\s*(?:month|mo)\\b", Pattern.CASE_INSENSITIVE);

    /** The highest yearly pay in lakhs a posting states ("15-20 LPA", "₹18,00,000", "₹1.5M – ₹2.5M", "₹60,000/month"), or null. */
    public static Double payLpa(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        Double best = null;
        Matcher m = LPA_RANGE.matcher(text);
        while (m.find()) {
            best = max(best, Math.max(Double.parseDouble(m.group(1)), Double.parseDouble(m.group(2))));
        }
        m = LPA_ONE.matcher(text);
        while (m.find()) {
            best = max(best, Double.parseDouble(m.group(1)));
        }
        m = RUPEES_M.matcher(text);
        while (m.find()) {
            best = max(best, Double.parseDouble(m.group(m.group(2) != null ? 2 : 1)) * 10);
        }
        m = RUPEES.matcher(text);
        while (m.find()) {
            double a = Double.parseDouble(m.group(1).replace(",", ""));
            double b = m.group(2) == null ? a : Double.parseDouble(m.group(2).replace(",", ""));
            double yearly = Math.max(a, b);
            if (yearly >= 100_000) {
                best = max(best, yearly / 100_000);
            }
        }
        m = MONTHLY.matcher(text);
        while (m.find()) {
            double monthly = m.group(1) != null ? Double.parseDouble(m.group(1).replace(",", "")) : Double.parseDouble(m.group(2)) * 1000;
            best = max(best, monthly * 12 / 100_000);
        }
        // a range's own numbers can't exceed 200 LPA for these jobs: anything bigger is a misread
        return best == null || best > 200 ? null : best;
    }

    private static Double max(Double a, double b) {
        return a == null || b > a ? b : a;
    }

    public static boolean onlyInSkippedPlaces(String location, List<String> skip, List<String> preferred) {
        if (location == null || location.isBlank() || skip.isEmpty()) {
            return false;
        }
        List<String> parts = java.util.Arrays.stream(location.split(";")).map(String::strip).filter(s -> !s.isEmpty()).toList();
        List<String> kept = parts.stream().filter(part -> !containsAny(lower(part), skip)).toList();
        if (kept.size() == parts.size()) {
            return false;
        }
        return kept.isEmpty() || !locationMatches(String.join("; ", kept), preferred);
    }

    /** Words that say the level, not the job: "intern" alone would also match "Product Management Intern". */
    private static final java.util.Set<String> LEVEL_WORDS = java.util.Set.of("intern", "internship", "graduate", "new grad",
            "trainee", "fresher", "junior", "associate", "entry level", "entry-level", "apprentice", "campus");

    /**
     * The title must contain one of your role titles. Level words (intern, graduate, junior…) only count
     * together with a role title, so a Java intern search doesn't pick up design or finance internships.
     */
    /** A job title from a search list that could fit you: one of your titles, none of your excluded words, not senior. */
    public static boolean worthOpening(String title, Profile profile) {
        String t = lower(title);
        return titleMatches(t, Profile.lines(profile.getTargetTitles())) && !containsAny(t, Profile.lines(profile.getExcludeTitleWords()))
                && !SENIOR.matcher(nz(title)).find();
    }

    static boolean titleMatches(String title, List<String> targets) {
        List<String> roles = targets.stream().filter(t -> !LEVEL_WORDS.contains(lower(t).strip())).toList();
        if (roles.isEmpty()) {
            return containsAny(title, targets);
        }
        return containsAny(title, roles);
    }

    private static boolean containsAny(String haystack, List<String> needles) {
        for (String n : needles) {
            if (containsWord(haystack, lower(n))) {
                return true;
            }
        }
        return false;
    }

    /** Whole-word match, so "java" does not match "javascript". */
    /** Other ways job posts write the same skill, so "Spring Boot" in your profile also matches "Spring" or "SpringBoot". */
    static final java.util.Map<String, List<String>> SYNONYMS = java.util.Map.ofEntries(
            java.util.Map.entry("spring boot", List.of("springboot", "spring")),
            java.util.Map.entry("spring", List.of("spring boot", "springboot")),
            java.util.Map.entry("javascript", List.of("js", "ecmascript", "es6")),
            java.util.Map.entry("typescript", List.of("ts")),
            java.util.Map.entry("node.js", List.of("nodejs", "node js", "node")),
            java.util.Map.entry("react", List.of("react.js", "reactjs")),
            java.util.Map.entry("postgresql", List.of("postgres", "psql")),
            java.util.Map.entry("kubernetes", List.of("k8s")),
            java.util.Map.entry("rest api", List.of("restful", "rest apis", "rest")),
            java.util.Map.entry("microservices", List.of("micro services", "microservice")),
            java.util.Map.entry("machine learning", List.of("ml")),
            java.util.Map.entry("aws", List.of("amazon web services")),
            java.util.Map.entry("ci/cd", List.of("cicd", "continuous integration")),
            java.util.Map.entry("hibernate", List.of("jpa")),
            java.util.Map.entry("mysql", List.of("sql")));

    static boolean skillMentioned(String text, String skill) {
        if (containsWord(text, skill)) {
            return true;
        }
        for (String alias : SYNONYMS.getOrDefault(skill, List.of())) {
            if (containsWord(text, alias)) {
                return true;
            }
        }
        return false;
    }

    static boolean containsWord(String haystack, String word) {
        if (word.isBlank()) {
            return false;
        }
        return Pattern.compile("(?<![a-z0-9])" + Pattern.quote(word) + "(?![a-z0-9])").matcher(haystack).find();
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    private static String lower(String s) {
        return s == null ? "" : s.toLowerCase(Locale.ROOT);
    }
}
