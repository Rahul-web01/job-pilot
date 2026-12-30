package com.jobpilot.outreach;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.jsoup.Jsoup;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import com.jobpilot.job.Job;
import com.jobpilot.job.JobRepository;

/**
 * Finds HR / hiring emails for a job, for free:
 * 1. addresses written in the job post,
 * 2. addresses published on the company's own public pages (careers, contact, about…), respecting robots.txt,
 * 3. if nothing HR-like is found, common inboxes like careers@ (marked as guesses).
 * It never logs in anywhere and never scrapes LinkedIn.
 */
@Service
public class EmailFinderService {

    private static final Logger log = LoggerFactory.getLogger(EmailFinderService.class);

    static final Pattern EMAIL = Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");
    private static final List<String> PAGES = List.of("", "/careers", "/jobs", "/contact", "/contact-us", "/about",
            "/about-us", "/company", "/team", "/join-us", "/work-with-us", "/hiring", "/life", "/culture", "/people",
            "/careers/", "/contact/", "/support", "/imprint", "/privacy-policy", "/terms");
    /** Homepage links worth following for an address (same site only). */
    private static final Pattern WORTH_FOLLOWING = Pattern.compile("career|job|join|hiring|contact|about|team|people|work-with|talent",
            Pattern.CASE_INSENSITIVE);
    private static final List<String> HR_WORDS = List.of("hr", "career", "recruit", "talent", "job", "hiring",
            "people", "hire", "resume", "cv");
    private static final List<String> SKIP_WORDS = List.of("noreply", "no-reply", "donotreply", "privacy", "legal",
            "abuse", "security", "gdpr", "dpo", "unsubscribe", "billing", "invoice", "example", "sentry", "wixpress",
            // inboxes that aren't for hiring: emailing them about a job looks careless
            "sales", "marketing", "press", "media", "partner", "investor", "ir@", "advertis", "procurement", "vendor");
    private static final Set<String> FILE_ENDINGS = Set.of(".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".css", ".js");

    private final JobRepository jobs;
    private final ContactRepository contacts;
    private final HttpClient http = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(Duration.ofSeconds(6))
            .build();

    public EmailFinderService(JobRepository jobs, ContactRepository contacts) {
        this.jobs = jobs;
        this.contacts = contacts;
    }

    public record Found(String email, ContactSource source, int confidence, String where) {
    }

    /** Runs the search for one job and saves what it finds. Returns a short summary for the page. */
    public String find(long jobId) {
        Job job = jobs.findById(jobId).orElseThrow();
        String domain = job.getCompanyDomain();
        if (domain != null && Domains.isJobBoard(domain)) { // saved earlier from the job site's address: not the company's
            domain = null;
        }
        if (domain == null) {
            domain = Domains.guess(job);
            if (domain != null) {
                job.setCompanyDomain(domain);
                jobs.save(job);
            }
        }

        Map<String, Found> found = new LinkedHashMap<>();
        // 1. In the job post: any domain counts (some companies use a separate hiring domain)
        for (String e : extract(job.getDescription())) {
            add(found, new Found(e, ContactSource.JOB_POST, rank(e, ContactSource.JOB_POST), "job post"));
        }
        if (domain == null) {
            save(jobId, found);
            return found.isEmpty()
                    ? "Couldn't work out the company's website. Type it in the box (e.g. stripe.com) and search again."
                    : "Found " + found.size() + " in the job post. Add the company website to search it too.";
        }

        // 2. The same company found for another job: reuse those addresses instead of reading its site again
        final String site = domain;
        Map<String, Found> known = new LinkedHashMap<>();
        for (Job other : jobs.findByCompanyDomain(site)) {
            if (other.getId().equals(jobId) || other.getContactsCheckedAt() == null) continue;
            for (Contact c : contacts.findByJobIdOrderByConfidenceDescIdAsc(other.getId())) {
                // only the company's own addresses: a gmail address in one job post belongs to that post alone
                // (copying those put one recruiter's address on 300+ unrelated jobs)
                if (c.getSource() != ContactSource.MANUAL && atDomain(c.getEmail(), site)) {
                    add(known, new Found(c.getEmail(), c.getSource(), c.getConfidence(), c.getFoundAt()));
                }
            }
        }
        if (!known.isEmpty()) {
            known.forEach((k, v) -> add(found, v));
            save(jobId, found);
            return "Reused " + known.size() + " address" + (known.size() == 1 ? "" : "es") + " already found for " + site + ".";
        }

        // 3. All public pages at once: the company site (fixed pages + career/contact links on its homepage),
        //    the job's own page, and the company's public GitHub profile
        Set<String> disallowed = robotsDisallowed(site);
        String home = fetch("https://" + site);
        String base = "https://" + site;
        if (home == null) {
            home = fetch("https://www." + site);
            base = "https://www." + site;
        }
        Set<String> urls = new LinkedHashSet<>();
        for (String path : PAGES) {
            if (!path.isEmpty() && !isDisallowed(path, disallowed)) urls.add(base + path);
        }
        if (home != null) {
            var m = Pattern.compile("href=[\"']([^\"'#]+)[\"']").matcher(home);
            while (m.find() && urls.size() < PAGES.size() + 12) {
                String href = m.group(1);
                if (!WORTH_FOLLOWING.matcher(href).find()) continue;
                try {
                    URI u = URI.create(base + "/").resolve(href.strip());
                    if (u.getHost() != null && (u.getHost().equals(site) || u.getHost().endsWith("." + site))
                            && !isDisallowed(u.getPath() == null ? "/" : u.getPath(), disallowed)) {
                        urls.add(u.toString());
                    }
                } catch (Exception e) {
                    // not a usable link
                }
            }
        }
        Map<String, String> pagesRead = new java.util.concurrent.ConcurrentHashMap<>();
        if (home != null) pagesRead.put(base + "/", home);
        String jobPage = job.getUrl();
        try (var pool = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            for (String u : urls) {
                pool.submit(() -> { String h = fetch(u); if (h != null) pagesRead.put(u, h); });
            }
            if (jobPage != null && jobPage.startsWith("http")) {
                pool.submit(() -> { String h = fetch(jobPage); if (h != null) pagesRead.put("job page", h); });
            }
            String org = Domains.slug(job.getCompany());
            if (org != null) {
                pool.submit(() -> { String h = fetch("https://api.github.com/orgs/" + org); if (h != null) pagesRead.put("GitHub", h); });
            }
        }
        int pages = 0;
        for (var page : pagesRead.entrySet()) {
            boolean own = !page.getKey().equals("job page") && !page.getKey().equals("GitHub");
            if (own) pages++;
            for (String e : extractFromHtml(page.getValue())) {
                // the company's own pages: only its own addresses; the job page and GitHub: any real company address
                boolean ours = e.endsWith("@" + site) || e.endsWith("." + site);
                // GitHub may be another company with the same name: only its address at this site counts;
                // the job page may list a separate hiring inbox, so an HR-looking address there counts too
                boolean keep = own || page.getKey().equals("GitHub") ? ours : ours || (looksLikeHr(e) && !Domains.jobSiteAddress(e));
                if (keep) {
                    add(found, new Found(e, ContactSource.WEBSITE, rank(e, ContactSource.WEBSITE),
                            own ? page.getKey().replaceFirst("^https?://", "") : page.getKey()));
                }
            }
        }

        // 4. Ask each address's mail server if it exists (nothing is sent): drop the ones that don't
        int dropped = 0;
        for (String e : new ArrayList<>(found.keySet()).subList(0, Math.min(8, found.size()))) {
            if (found.get(e).source() != ContactSource.MANUAL && MailboxCheck.check(e) == MailboxCheck.Result.MISSING) {
                found.remove(e);
                dropped++;
            }
        }
        // 5. No HR inbox published: try the usual names and keep only the ones their mail server confirms
        boolean hasHrInbox = found.keySet().stream().anyMatch(EmailFinderService::looksLikeHr);
        int guessed = 0;
        if (!hasHrInbox && Domains.hasMx(domain)) {
            List<String> unsure = new ArrayList<>();
            for (String local : List.of("careers", "hr", "recruiting", "jobs", "talent", "hiring", "recruitment", "people",
                    "career", "hr.india", "careers.india", "talentacquisition")) {
                String e = local + "@" + domain;
                if (bounced(e)) continue;
                MailboxCheck.Result r = MailboxCheck.check(e);
                if (r == MailboxCheck.Result.EXISTS) {
                    add(found, new Found(e, ContactSource.VERIFIED, ContactSource.VERIFIED.getConfidence(), "their mail server confirmed it"));
                } else if (r == MailboxCheck.Result.UNKNOWN && unsure.size() < 2) {
                    unsure.add(e);
                }
                if (found.keySet().stream().filter(EmailFinderService::looksLikeHr).count() >= 2) break;
            }
            if (found.keySet().stream().noneMatch(EmailFinderService::looksLikeHr)) {
                for (String e : unsure) { // the server wouldn't say: clearly-marked guesses, never bulk-emailed
                    add(found, new Found(e, ContactSource.GUESSED, ContactSource.GUESSED.getConfidence(), "common inbox name"));
                    guessed++;
                }
            }
        }
        save(jobId, found);
        int real = found.size() - guessed;
        return "Checked the job post and " + pages + " page" + (pages == 1 ? "" : "s") + " on " + domain + ": found "
                + real + " published address" + (real == 1 ? "" : "es")
                + (guessed > 0 ? " and added " + guessed + " common inbox guesses" : "")
                + (dropped > 0 ? "; " + dropped + " address" + (dropped == 1 ? "" : "es") + " their mail server says don't exist were left out" : "") + ".";
    }

    /**
     * For a person you found yourself (e.g. a recruiter's name on the careers page or LinkedIn):
     * adds the usual company email patterns as guesses. Returns how many were added.
     */
    public int addPersonGuesses(long jobId, String fullName, String role) {
        Job job = jobs.findById(jobId).orElseThrow();
        String domain = job.getCompanyDomain();
        String[] parts = fullName.strip().toLowerCase(Locale.ROOT).replaceAll("[^a-z ]", "").split("\\s+");
        if (domain == null || parts.length == 0 || parts[0].isEmpty()) {
            return 0;
        }
        String f = parts[0];
        String l = parts.length > 1 ? parts[parts.length - 1] : "";
        List<String> locals = l.isEmpty() ? List.of(f)
                : List.of(f + "." + l, f, f + l, f.charAt(0) + l, f + "_" + l, f + l.charAt(0));
        int added = 0;
        for (String local : locals) {
            String email = local + "@" + domain;
            if (contacts.findByJobIdAndEmailIgnoreCase(jobId, email).isEmpty() && !bounced(email)) {
                Contact c = new Contact();
                c.setJobId(jobId);
                c.setEmail(email);
                c.setName(capitalize(fullName.strip()));
                c.setRole(role == null || role.isBlank() ? null : role.strip());
                c.setSource(ContactSource.GUESSED);
                // first.last is the most common pattern, so rank it a little higher
                c.setConfidence(added == 0 ? 30 : 15);
                c.setFoundAt("pattern for " + domain);
                c.setCreatedAt(Instant.now());
                contacts.save(c);
                added++;
            }
        }
        return added;
    }

    /** An address you already know (e.g. from a LinkedIn post or a friend). */
    public void addManual(long jobId, String email, String name, String role) {
        String e = email.strip().toLowerCase(Locale.ROOT);
        if (!EMAIL.matcher(e).matches()) {
            throw new IllegalArgumentException("That doesn't look like an email address.");
        }
        Contact c = contacts.findByJobIdAndEmailIgnoreCase(jobId, e).orElseGet(Contact::new);
        c.setJobId(jobId);
        c.setEmail(e);
        c.setName(name == null || name.isBlank() ? c.getName() : capitalize(name.strip()));
        c.setRole(role == null || role.isBlank() ? c.getRole() : role.strip());
        c.setSource(ContactSource.MANUAL);
        c.setConfidence(ContactSource.MANUAL.getConfidence());
        c.setFoundAt("added by you");
        if (c.getCreatedAt() == null) {
            c.setCreatedAt(Instant.now());
        }
        contacts.save(c);
    }

    @org.springframework.beans.factory.annotation.Autowired
    private OutreachEmailRepository outreachEmails;

    @org.springframework.beans.factory.annotation.Autowired(required = false)
    private BouncedAddresses bouncedList;

    /* True when an email to this address bounced before: it doesn't exist, so it's never found again. */
    /**
     * Every 20 minutes, up to 150 older guessed addresses (careers@, hr@…) are checked with their mail server, nothing
     * sent: confirmed ones become trusted, missing ones are removed with their unsent drafts.
     */
    @org.springframework.scheduling.annotation.Scheduled(fixedDelay = 20 * 60 * 1000, initialDelay = 3 * 60 * 1000)
    public void checkGuesses() {
        int ok = 0, gone = 0;
        for (Contact c : contacts.findTop150BySourceAndCheckedAtIsNullOrderByIdDesc(ContactSource.GUESSED)) {
            MailboxCheck.Result r = MailboxCheck.check(c.getEmail());
            if (r == MailboxCheck.Result.MISSING) {
                if (bouncedList != null) bouncedList.add(c.getEmail());
                if (outreachEmails != null) {
                    outreachEmails.findByToEmailIgnoreCaseAndStatusIn(c.getEmail(), List.of(OutreachStatus.DRAFT, OutreachStatus.DRAFTING))
                            .forEach(outreachEmails::delete);
                }
                contacts.delete(c);
                gone++;
                continue;
            }
            if (r == MailboxCheck.Result.EXISTS) {
                c.setSource(ContactSource.VERIFIED);
                c.setConfidence(rank(c.getEmail(), ContactSource.VERIFIED));
                ok++;
            }
            c.setCheckedAt(java.time.Instant.now());
            contacts.save(c);
        }
        if (ok + gone > 0) log.info("Checked guessed emails: {} confirmed, {} don't exist (removed)", ok, gone);
    }

    boolean bounced(String email) {
        return (bouncedList != null && bouncedList.contains(email))
                || (outreachEmails != null && outreachEmails.existsByToEmailIgnoreCaseAndErrorStartingWith(email, "Bounced"));
    }

    private void save(long jobId, Map<String, Found> found) {
        for (Found f : found.values()) {
            var existing = contacts.findByJobIdAndEmailIgnoreCase(jobId, f.email());
            if (existing.isPresent() || bounced(f.email())) {
                continue;
            }
            Contact c = new Contact();
            c.setJobId(jobId);
            c.setEmail(f.email());
            c.setSource(f.source());
            c.setConfidence(f.confidence());
            c.setFoundAt(f.where());
            c.setCreatedAt(Instant.now());
            contacts.save(c);
        }
    }

    private static void add(Map<String, Found> found, Found f) {
        if (Domains.jobSiteAddress(f.email())) {
            return; // careers@linkedin.com and the like: never the hiring company
        }
        Found old = found.get(f.email());
        if (old == null || old.confidence() < f.confidence()) {
            found.put(f.email(), f);
        }
    }

    /** Higher for HR-type inboxes, lower for general ones like info@ or support@. */
    static int rank(String email, ContactSource source) {
        String local = email.substring(0, email.indexOf('@'));
        int base = source.getConfidence();
        if (looksLikeHr(email)) {
            return Math.min(99, base + 5);
        }
        if (local.matches("(info|hello|contact|support|help|sales|admin|team|office|enquiries|inquiries)")) {
            return base - 35;
        }
        return base - 10; // probably a person
    }

    static boolean looksLikeHr(String email) {
        String local = email.substring(0, email.indexOf('@'));
        return HR_WORDS.stream().anyMatch(local::contains);
    }

    /** Emails written in plain text. */
    static Set<String> extract(String text) {
        Set<String> out = new LinkedHashSet<>();
        if (text == null) {
            return out;
        }
        Matcher m = EMAIL.matcher(text);
        while (m.find()) {
            String e = clean(m.group());
            if (e != null) {
                out.add(e);
            }
        }
        return out;
    }

    /** Emails on a web page: visible text, mailto: links and Cloudflare-hidden addresses. */
    static Set<String> extractFromHtml(String html) {
        var doc = Jsoup.parse(html);
        Set<String> out = new LinkedHashSet<>(extract(doc.text()));
        for (var a : doc.select("a[href^=mailto:]")) {
            String addr = a.attr("href").substring(7).split("\\?")[0];
            out.addAll(extract(java.net.URLDecoder.decode(addr, java.nio.charset.StandardCharsets.UTF_8)));
        }
        for (var el : doc.select("[data-cfemail]")) {
            String decoded = decodeCloudflare(el.attr("data-cfemail"));
            if (decoded != null) {
                out.addAll(extract(decoded));
            }
        }
        return out;
    }

    static String clean(String raw) {
        String e = raw.toLowerCase(Locale.ROOT).replaceAll("^[._-]+|[._-]+$", "");
        if (SKIP_WORDS.stream().anyMatch(e::contains)) {
            return null;
        }
        String local = e.substring(0, Math.max(0, e.indexOf('@')));
        // page text glued to the address ("Email:hello@" → emailhello@), placeholders and ids: not real inboxes
        if (local.matches("(email|mail|e-mail|mailto)[a-z].*|name|your.?name|yourname|first.?name|user|username|import|test|abc|xyz")
                || local.matches(".*\\d{5,}.*") || local.length() > 40) {
            return null;
        }
        for (String ending : FILE_ENDINGS) {
            if (e.endsWith(ending)) {
                return null; // e.g. logo@2x.png
            }
        }
        return EMAIL.matcher(e).matches() ? e : null;
    }

    /** Cloudflare "email protection" hides addresses as hex XOR'd with the first byte. */
    static String decodeCloudflare(String hex) {
        try {
            int key = Integer.parseInt(hex.substring(0, 2), 16);
            StringBuilder sb = new StringBuilder();
            for (int i = 2; i + 1 < hex.length(); i += 2) {
                sb.append((char) (Integer.parseInt(hex.substring(i, i + 2), 16) ^ key));
            }
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }

    /** Paths that robots.txt asks all bots not to visit. */
    private Set<String> robotsDisallowed(String domain) {
        Set<String> out = new LinkedHashSet<>();
        String txt = fetch("https://" + domain + "/robots.txt");
        if (txt == null) {
            return out;
        }
        boolean forAll = false;
        for (String line : txt.split("\n")) {
            String l = line.strip();
            String lower = l.toLowerCase(Locale.ROOT);
            if (lower.startsWith("user-agent:")) {
                forAll = l.substring(11).strip().equals("*");
            } else if (forAll && lower.startsWith("disallow:")) {
                String path = l.substring(9).strip();
                if (!path.isEmpty()) {
                    out.add(path);
                }
            }
        }
        return out;
    }

    static boolean isDisallowed(String path, Set<String> disallowed) {
        for (String d : disallowed) {
            if (d.equals("/") || path.startsWith(d.replace("*", ""))) {
                return true;
            }
        }
        return false;
    }

    /** GETs a page (max ~1 MB), or null if it fails. */
    private String fetch(String url) {
        try {
            var req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(6))
                    .header("User-Agent", "Mozilla/5.0 (JobPilot personal job search)")
                    .header("Accept", "text/html,text/plain")
                    .GET().build();
            var res = http.send(req, HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return null;
            }
            String body = res.body();
            return body.length() > 1_000_000 ? body.substring(0, 1_000_000) : body;
        } catch (Exception e) {
            log.debug("Fetch {} failed: {}", url, e.getMessage());
            return null;
        }
    }

    private static String capitalize(String name) {
        List<String> out = new ArrayList<>();
        for (String w : name.split("\\s+")) {
            out.add(w.isEmpty() ? w : Character.toUpperCase(w.charAt(0)) + w.substring(1));
        }
        return String.join(" ", out);
    }

    /** True when the address is at the site or one of its subdomains (hr@stripe.com, jobs@careers.stripe.com). */
    static boolean atDomain(String email, String site) {
        if (email == null || site == null || !email.contains("@")) {
            return false;
        }
        String d = email.substring(email.lastIndexOf('@') + 1).toLowerCase(java.util.Locale.ROOT);
        String s = site.toLowerCase(java.util.Locale.ROOT);
        return d.equals(s) || d.endsWith("." + s);
    }

    public java.util.Set<Long> jobsWithContacts() {
        return contacts.jobIdsWithContacts();
    }
}
