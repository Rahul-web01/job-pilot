package com.jobpilot.source;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import com.jobpilot.profile.Profile;
import com.jobpilot.search.BoardSearch;
import com.jobpilot.search.JobMatcher;

/**
 * LinkedIn jobs from its public (signed-out) job list, so searching doesn't depend on LinkedIn's changing signed-in
 * pages. Only entry-level and internship jobs from the last 14 days in India, and only jobs that apply on the
 * company's own site: Easy Apply jobs are left out. Applying still happens in your Chrome (the extension presses
 * "Apply on company website").
 */
@Component
public class LinkedInGuestSource implements JobSource {

    private static final Logger log = LoggerFactory.getLogger(LinkedInGuestSource.class);
    private static final String UA = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36";
    private static final String LIST = "https://www.linkedin.com/jobs-guest/jobs/api/seeMoreJobPostings/search?location=India"
            + "&f_TPR=r1209600&f_E=1%2C2&keywords=";
    private static final String POSTING = "https://www.linkedin.com/jobs-guest/jobs/api/jobPosting/";
    static final int PAGES = 3;
    /** LinkedIn's "Remote" workplace filter. */
    static final String REMOTE = "&f_WT=2";
    /** Job pages read per search round: LinkedIn slows down (429) anyone reading faster than a person. */
    static final int MAX_POSTINGS = 260;
    private static final Pattern ID = Pattern.compile("jobPosting:(\\d+)");

    /**
     * Big employers whose own career sites can't be read without a browser (TCS, Cognizant, Capgemini...): their
     * LinkedIn postings, searched by company name. Only cards posted by that company are kept, and only ones that
     * apply on the company's own site (never Easy Apply).
     */
    /** Where the next round's company searches start. */
    private final java.util.concurrent.atomic.AtomicInteger nextCompany = new java.util.concurrent.atomic.AtomicInteger();

    static final Map<String, Pattern> COMPANIES = Map.ofEntries(
            Map.entry("Tata Consultancy Services", Pattern.compile("(?i)tata consultancy|\\btcs\\b")),
            Map.entry("Cognizant", Pattern.compile("(?i)cognizant")),
            Map.entry("Capgemini", Pattern.compile("(?i)capgemini")),
            Map.entry("Tech Mahindra", Pattern.compile("(?i)tech mahindra")),
            Map.entry("Improving InfraCloud", Pattern.compile("(?i)infracloud|^improving\\b")),
            Map.entry("Allstate", Pattern.compile("(?i)allstate")),
            Map.entry("EY", Pattern.compile("(?i)^ey\\b|ernst ?& ?young|\\bEY GDS\\b")),
            Map.entry("KPMG", Pattern.compile("(?i)kpmg")),
            Map.entry("HubSpot", Pattern.compile("(?i)hubspot")),
            Map.entry("3M", Pattern.compile("(?i)^3m\\b")),
            Map.entry("Flipkart", Pattern.compile("(?i)flipkart")),
            Map.entry("Zomato", Pattern.compile("(?i)zomato|^eternal\\b|blinkit")),
            Map.entry("Atlassian", Pattern.compile("(?i)atlassian")),
            Map.entry("PhonePe", Pattern.compile("(?i)phonepe")),
            Map.entry("Uber", Pattern.compile("(?i)^uber\\b")),
            Map.entry("Intuit", Pattern.compile("(?i)^intuit\\b")),
            Map.entry("Zepto", Pattern.compile("(?i)zepto")),
            Map.entry("Paytm", Pattern.compile("(?i)paytm|one97")),
            Map.entry("Zoho", Pattern.compile("(?i)^zoho\\b")),
            Map.entry("Postman", Pattern.compile("(?i)postman")),
            Map.entry("BrowserStack", Pattern.compile("(?i)browserstack")),
            Map.entry("ServiceNow", Pattern.compile("(?i)servicenow")),
            Map.entry("Cisco", Pattern.compile("(?i)^cisco\\b")),
            Map.entry("Apple", Pattern.compile("(?i)^apple\\b")),
            Map.entry("Meta", Pattern.compile("(?i)^meta\\b")),
            Map.entry("Amazon", Pattern.compile("(?i)^amazon\\b|^aws\\b")),
            Map.entry("Swiggy", Pattern.compile("(?i)swiggy")),
            Map.entry("Myntra", Pattern.compile("(?i)myntra")),
            Map.entry("Nutanix", Pattern.compile("(?i)nutanix")),
            Map.entry("Juspay", Pattern.compile("(?i)juspay")),
            Map.entry("Walmart Global Tech", Pattern.compile("(?i)walmart")),
            Map.entry("Netflix", Pattern.compile("(?i)^netflix\\b")),
            Map.entry("Google", Pattern.compile("(?i)^google\\b")),
            Map.entry("Microsoft", Pattern.compile("(?i)^microsoft\\b")),
            Map.entry("Salesforce", Pattern.compile("(?i)salesforce")),
            Map.entry("Adobe", Pattern.compile("(?i)^adobe\\b")),
            Map.entry("Oracle", Pattern.compile("(?i)^oracle\\b")),
            Map.entry("Goldman Sachs", Pattern.compile("(?i)goldman sachs")),
            Map.entry("Deutsche Bank", Pattern.compile("(?i)deutsche bank")),
            Map.entry("Wells Fargo", Pattern.compile("(?i)wells fargo")),
            Map.entry("UBS", Pattern.compile("(?i)^ubs\\b")),
            Map.entry("Nomura", Pattern.compile("(?i)nomura")),
            Map.entry("Fidelity Investments", Pattern.compile("(?i)fidelity")),
            Map.entry("Broadcom", Pattern.compile("(?i)broadcom")),
            Map.entry("NXP Semiconductors", Pattern.compile("(?i)^nxp\\b")),
            Map.entry("Philips", Pattern.compile("(?i)philips")),
            Map.entry("GE HealthCare", Pattern.compile("(?i)ge healthcare")),
            Map.entry("Motorola Solutions", Pattern.compile("(?i)motorola")),
            Map.entry("Thomson Reuters", Pattern.compile("(?i)thomson reuters")),
            Map.entry("Wolters Kluwer", Pattern.compile("(?i)wolters kluwer")),
            Map.entry("Gartner", Pattern.compile("(?i)gartner")),
            Map.entry("Novartis", Pattern.compile("(?i)novartis")),
            Map.entry("Johnson & Johnson", Pattern.compile("(?i)johnson ?& ?johnson")),
            Map.entry("Shell", Pattern.compile("(?i)^shell\\b")),
            Map.entry("Maersk", Pattern.compile("(?i)maersk")),
            Map.entry("Western Digital", Pattern.compile("(?i)western digital")),
            Map.entry("Autodesk", Pattern.compile("(?i)autodesk")),
            Map.entry("PTC", Pattern.compile("(?i)^ptc\\b")),
            Map.entry("Bank of America", Pattern.compile("(?i)bank of america")),
            Map.entry("Barclays", Pattern.compile("(?i)barclays")),
            Map.entry("Citi", Pattern.compile("(?i)^citi(bank|group)?\\b")),
            Map.entry("HSBC", Pattern.compile("(?i)hsbc")),
            Map.entry("Morgan Stanley", Pattern.compile("(?i)morgan stanley")),
            Map.entry("JPMorganChase", Pattern.compile("(?i)jp ?morgan")),
            Map.entry("American Express", Pattern.compile("(?i)american express")),
            Map.entry("Mastercard", Pattern.compile("(?i)mastercard")),
            Map.entry("Visa", Pattern.compile("(?i)^visa\\b")),
            Map.entry("BNY", Pattern.compile("(?i)^bny\\b|bank of new york")),
            Map.entry("State Street", Pattern.compile("(?i)state street")),
            Map.entry("BlackRock", Pattern.compile("(?i)blackrock")),
            Map.entry("Standard Chartered", Pattern.compile("(?i)standard chartered")),
            Map.entry("NatWest", Pattern.compile("(?i)natwest")),
            Map.entry("Lloyds Technology Centre", Pattern.compile("(?i)lloyds")),
            Map.entry("Societe Generale", Pattern.compile("(?i)soci[eé]t[eé] g[eé]n[eé]rale")),
            Map.entry("BNP Paribas", Pattern.compile("(?i)bnp paribas")),
            Map.entry("LTIMindtree", Pattern.compile("(?i)ltimindtree")),
            Map.entry("Mphasis", Pattern.compile("(?i)mphasis")),
            Map.entry("Persistent Systems", Pattern.compile("(?i)persistent")),
            Map.entry("Hexaware", Pattern.compile("(?i)hexaware")),
            Map.entry("Coforge", Pattern.compile("(?i)coforge")),
            Map.entry("Zensar", Pattern.compile("(?i)zensar")),
            Map.entry("Birlasoft", Pattern.compile("(?i)birlasoft")),
            Map.entry("Genpact", Pattern.compile("(?i)genpact")),
            Map.entry("EXL", Pattern.compile("(?i)^exl\\b")),
            Map.entry("Virtusa", Pattern.compile("(?i)virtusa")),
            Map.entry("NTT DATA", Pattern.compile("(?i)ntt data")),
            Map.entry("DXC Technology", Pattern.compile("(?i)dxc")),
            Map.entry("Siemens", Pattern.compile("(?i)^siemens\\b")),
            Map.entry("Bosch", Pattern.compile("(?i)bosch")),
            Map.entry("Samsung", Pattern.compile("(?i)samsung")));

    @Override
    public String name() {
        return "linkedin";
    }

    record Card(String id, String title, String company, String location, String date) {
    }

    @Override
    public List<JobPosting> fetch(Profile profile) {
        List<String> words = Profile.lines(profile.getBoardSearches());
        if (words.isEmpty()) {
            words = BoardSearch.DEFAULT_SEARCHES;
        }
        Map<String, Card> cards = Collections.synchronizedMap(new LinkedHashMap<>());
        // each search twice: all jobs in India, and remote jobs open to people in India (LinkedIn's "Remote" filter)
        List<String> searches = new ArrayList<>();
        for (String w : words) {
            String q = java.net.URLEncoder.encode(w, java.nio.charset.StandardCharsets.UTF_8);
            searches.add(q);
            searches.add(q + REMOTE);
        }
        // stops reading in time to hand back what it has: the search gives each source 12 minutes, then drops it
        long deadline = System.nanoTime() + java.time.Duration.ofMinutes(10).toNanos();
        long listsUntil = System.nanoTime() + java.time.Duration.ofMinutes(4).toNanos();
        Parallel.each(searches, 1, (String q) -> {
            for (int page = 0; page < PAGES && System.nanoTime() < listsUntil; page++) {
                Document d = get(LIST + q + "&start=" + page * 10);
                if (d == null) {
                    return;
                }
                List<Card> found = cards(d);
                found.forEach(c -> cards.putIfAbsent(c.id(), c));
                if (found.size() < 10) {
                    return;
                }
            }
        });
        long companiesUntil = System.nanoTime() + java.time.Duration.ofMinutes(2).toNanos();
        // then the big employers by name (one page each, at most 2 minutes): after your searches, so LinkedIn
        // slowing down never costs your own searches
        // too many to search every round: each round carries on where the last one stopped
        List<Map.Entry<String, Pattern>> all = new ArrayList<>(new java.util.TreeMap<>(COMPANIES).entrySet());
        int from = nextCompany.get() % all.size();
        for (int i = 0; i < all.size(); i++) {
            if (System.nanoTime() > companiesUntil) break;
            Map.Entry<String, Pattern> co = all.get((from + i) % all.size());
            nextCompany.set((from + i + 1) % all.size());
            Document d = get(LIST + java.net.URLEncoder.encode(co.getKey(), java.nio.charset.StandardCharsets.UTF_8));
            if (d == null) continue;
            cards(d).stream().filter(c -> c.company() != null && co.getValue().matcher(c.company()).find())
                    .forEach(c -> cards.putIfAbsent(c.id(), c));
        }
        List<Card> todo = new ArrayList<>(cards.values()).stream()
                .filter(c -> c.title() != null && JobMatcher.worthOpening(c.title(), profile)).limit(MAX_POSTINGS).toList();
        List<JobPosting> out = Collections.synchronizedList(new ArrayList<>());
        int[] easy = {0};
        Parallel.each(todo, 2, (Card c) -> {
            if (System.nanoTime() > deadline) {
                return;
            }
            Document d = get(POSTING + c.id());
            if (d == null) {
                return;
            }
            if (!offsite(d)) { // Easy Apply: not used
                synchronized (easy) {
                    easy[0]++;
                }
                return;
            }
            Element body = d.selectFirst(".show-more-less-html__markup, .description__text");
            out.add(new JobPosting("linkedin", c.id(), "linkedin", c.company() == null || c.company().isBlank() ? "Unknown company" : c.company(),
                    c.title(), c.location(), "https://www.linkedin.com/jobs/view/" + c.id() + "/", body == null ? "" : body.text(),
                    posted(c.date())));
        });
        log.info("linkedin (public list): {} cards, {} worth opening, {} apply on company site, {} Easy Apply left out",
                cards.size(), todo.size(), out.size(), easy[0]);
        return out;
    }

    /** True when the job applies on the company's own site (LinkedIn shows "Apply" with an off-site icon). */
    static boolean offsite(Document d) {
        return d.html().contains("offsite-apply");
    }

    static List<Card> cards(Document d) {
        List<Card> out = new ArrayList<>();
        for (Element li : d.select("li")) {
            Element card = li.selectFirst("[data-entity-urn]");
            Matcher m = ID.matcher(card == null ? li.html() : card.attr("data-entity-urn"));
            if (!m.find()) {
                continue;
            }
            Element time = li.selectFirst("time[datetime]");
            out.add(new Card(m.group(1), text(li, ".base-search-card__title"), text(li, ".base-search-card__subtitle"),
                    text(li, ".job-search-card__location"), time == null ? null : time.attr("datetime")));
        }
        return out;
    }

    private static String text(Element e, String css) {
        Element x = e.selectFirst(css);
        return x == null ? null : x.text().strip();
    }

    static java.time.Instant posted(String date) {
        try {
            return date == null ? null : LocalDate.parse(date).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (java.time.format.DateTimeParseException e) {
            return null;
        }
    }

    /** One page, waiting and trying again once when LinkedIn says "too many requests". */
    private static Document get(String url) {
        for (int attempt = 0; attempt < 4; attempt++) {
            try {
                Thread.sleep(1500 + (long) (Math.random() * 1500));
                return Jsoup.connect(url).userAgent(UA).timeout(20_000).get();
            } catch (org.jsoup.HttpStatusException e) {
                if (e.getStatusCode() != 429) {
                    return null;
                }
                try {
                    Thread.sleep(15_000L * (attempt + 1));
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return null;
                }
            } catch (java.io.IOException e) {
                log.debug("LinkedIn page {} failed: {}", url, e.getMessage());
                return null;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return null;
            }
        }
        return null;
    }
}
