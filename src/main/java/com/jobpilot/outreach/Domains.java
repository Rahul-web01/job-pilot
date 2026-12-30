package com.jobpilot.outreach;

import java.net.URI;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import javax.naming.directory.Attribute;
import javax.naming.directory.InitialDirContext;

import com.jobpilot.job.Job;

/** Works out a company's email domain and checks it can receive mail. Free: uses plain DNS. */
public final class Domains {

    /** Job-board hosts: these are never the company's own domain. */
    private static final Set<String> JOB_BOARDS = Set.of(
            "greenhouse.io", "lever.co", "remotive.com", "workable.com", "ashbyhq.com", "smartrecruiters.com",
            "myworkdayjobs.com", "icims.com", "linkedin.com", "indeed.com", "naukri.com", "wellfound.com",
            // job boards and hiring tools JobPilot also uses: their own inboxes are not the company's
            "himalayas.app", "careers-page.com", "manatal.com", "keka.com", "zohorecruit.com", "zohorecruit.in",
            "breezy.hr", "recruitee.com", "pinpointhq.com", "dover.com", "jobicy.com", "remoteok.com",
            // Indian and other job sites the extension reads: a job found there is not that site's own opening
            "shine.com", "apna.co", "apna.com", "glassdoor.co.in", "glassdoor.com", "foundit.in", "monsterindia.com",
            "timesjobs.com", "hirist.tech", "hirist.com", "instahyre.com", "freshersworld.com", "cutshort.io",
            "weworkremotely.com", "arbeitnow.com", "rippling.com", "internshala.com", "myinternships.in", "ycombinator.com",
            "workatastartup.com", "hiring.cafe", "hiringcafe.com", "google.com", "jobs.google.com", "simplyhired.com",
            "talentvelo.in", "unojobs.com", "jobdha.com", "careerscan.in", "careerfit.ai", "wherewework.com",
            "freshershunt.in", "yohire.in", "techible.io", "talynce.com", "mailermen.com", "associative.in");

    private static final Set<String> TWO_PART_SUFFIXES = Set.of("co.in", "co.uk", "com.au", "co.jp", "com.br", "com.sg");

    private Domains() {
    }

    /** Best guess for the company's domain, or null if none can be confirmed. */
    public static String guess(Job job) {
        String fromUrl = registrable(host(job.getUrl()));
        if (fromUrl != null && !isJobBoard(fromUrl) && hasMx(fromUrl)) {
            return fromUrl;
        }
        // a job's "board" is often the job site itself (linkedin, naukri…): then only the company name counts
        String board = slug(job.getBoard());
        boolean boardIsSite = board == null || JOB_BOARDS.stream().anyMatch(b -> b.startsWith(board + "."));
        String base = slug(boardIsSite ? job.getCompany() : job.getBoard());
        if (base == null) {
            return null;
        }
        String key = base + "|" + String.valueOf(bareName(job.getCompany()));
        String known = BY_COMPANY.get(key);
        if (known != null) { // the same company's other jobs: no need to look it up again
            return known.isEmpty() ? null : known;
        }
        String found = lookUp(base, job.getCompany());
        BY_COMPANY.put(key, found == null ? "" : found);
        return found;
    }

    /** Companies looked up already (their website, or "" when none was found), at most 5,000. */
    private static final java.util.Map<String, String> BY_COMPANY = java.util.Collections.synchronizedMap(
            new java.util.LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<String, String> eldest) {
                    return size() > 5_000;
                }
            });

    private static String lookUp(String base, String company) {
        // "G2i Inc." → g2iinc.com, then without the legal words → g2i.co
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        names.add(base);
        String bare = bareName(company);
        if (bare != null && bare.length() >= 4) { // 3-letter names (abc.com) too often belong to someone else
            names.add(bare);
        }
        for (String name : names) {
            for (String tld : List.of(".com", ".in", ".io", ".co", ".ai")) {
                if (!isJobBoard(name + tld) && hasMx(name + tld)) {
                    return name + tld;
                }
            }
        }
        // the name alone ("KRIS INFO TECH" → krisinfotech.com fails): ask a public company directory
        return byName(company);
    }

    private static final java.net.http.HttpClient HTTP = java.net.http.HttpClient.newBuilder()
            .connectTimeout(java.time.Duration.ofSeconds(8)).followRedirects(java.net.http.HttpClient.Redirect.NORMAL).build();
    private static final java.util.regex.Pattern SUGGESTION = java.util.regex.Pattern.compile("\\{\"name\":\"([^\"]*)\",\"domain\":\"([^\"]+)\"");

    /**
     * The company's website from Clearbit's free name lookup (no key). Only a company with the same name (after
     * dropping "Pvt Ltd", "Technologies"…) and a working mail server counts, so a similar-sounding company isn't used.
     */
    static String byName(String company) {
        String want = bareName(company);
        if (want == null || want.length() < 4) {
            return null;
        }
        try {
            var req = java.net.http.HttpRequest.newBuilder(URI.create("https://autocomplete.clearbit.com/v1/companies/suggest?query="
                    + java.net.URLEncoder.encode(company.strip(), java.nio.charset.StandardCharsets.UTF_8)))
                    .timeout(java.time.Duration.ofSeconds(10)).header("User-Agent", "Mozilla/5.0 (JobPilot)").build();
            var res = HTTP.send(req, java.net.http.HttpResponse.BodyHandlers.ofString());
            if (res.statusCode() != 200) {
                return null;
            }
            return pick(want, res.body());
        } catch (java.io.IOException e) {
            return null;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    /** The first suggestion with exactly the wanted name, that isn't a job site and can receive email. */
    static String pick(String want, String json) {
        var m = SUGGESTION.matcher(json == null ? "" : json);
        while (m.find()) {
            String d = registrable(m.group(2).toLowerCase(Locale.ROOT));
            if (want.equals(bareName(m.group(1))) && d != null && !isJobBoard(d) && hasMx(d)) {
                return d;
            }
        }
        return null;
    }

    /** Only legal words are dropped: "Kris Infotech" and "KRIS INFO TECH Pvt Ltd" are the same, "Kris" is not. */
    private static final java.util.regex.Pattern NAME_NOISE = java.util.regex.Pattern.compile(
            "\\b(private|pvt|limited|ltd|llp|llc|inc|corp|corporation|company|co|india|the)\\b");

    /** "KRIS INFO TECH Pvt. Ltd." → "krisinfotech"; letters and digits only. */
    static String bareName(String name) {
        if (name == null) {
            return null;
        }
        String s = NAME_NOISE.matcher(name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9 ]", " ")).replaceAll(" ");
        s = s.replaceAll("[^a-z0-9]", "");
        return s.isEmpty() ? null : s;
    }

    /** Cleans what the user typed: "https://www.stripe.com/jobs" becomes "stripe.com". */
    public static String normalize(String input) {
        if (input == null || input.isBlank()) {
            return null;
        }
        String s = input.strip().toLowerCase(Locale.ROOT);
        if (!s.contains("://")) {
            s = "https://" + s;
        }
        return registrable(host(s));
    }

    static String host(String url) {
        try {
            return url == null ? null : URI.create(url.strip()).getHost();
        } catch (Exception e) {
            return null;
        }
    }

    /** "careers.stripe.com" → "stripe.com", "jobs.tata.co.in" → "tata.co.in". */
    static String registrable(String host) {
        if (host == null || !host.contains(".")) {
            return null;
        }
        String[] parts = host.toLowerCase(Locale.ROOT).split("\\.");
        int n = parts.length;
        if (n >= 3 && TWO_PART_SUFFIXES.contains(parts[n - 2] + "." + parts[n - 1])) {
            return parts[n - 3] + "." + parts[n - 2] + "." + parts[n - 1];
        }
        return parts[n - 2] + "." + parts[n - 1];
    }

    static boolean isJobBoard(String domain) {
        return JOB_BOARDS.contains(domain);
    }

    /** An address at a job site (careers@linkedin.com): never the hiring company, never emailed. */
    public static boolean jobSiteAddress(String email) {
        if (email == null || !email.contains("@")) {
            return true;
        }
        String d = registrable(email.substring(email.indexOf('@') + 1).strip().toLowerCase(Locale.ROOT));
        return d == null || isJobBoard(d);
    }

    /** Lowercase letters and digits only: "Razorpay Software" → "razorpaysoftware". */
    static String slug(String name) {
        if (name == null) {
            return null;
        }
        String s = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]", "");
        return s.isEmpty() ? null : s;
    }

    /** True if the domain has an MX record, i.e. it can receive email. */
    public static boolean hasMx(String domain) {
        if (domain == null || domain.isBlank()) {
            return false;
        }
        try {
            var env = new Hashtable<String, String>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "2000");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            var ctx = new InitialDirContext(env);
            Attribute mx = ctx.getAttributes(domain, new String[] { "MX" }).get("MX");
            ctx.close();
            return mx != null && mx.size() > 0;
        } catch (Exception e) {
            return false;
        }
    }
}
