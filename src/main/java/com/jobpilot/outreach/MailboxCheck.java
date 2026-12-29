package com.jobpilot.outreach;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import javax.naming.directory.Attribute;
import javax.naming.directory.InitialDirContext;

/**
 * Asks a company's mail server whether an address exists, without sending anything: connect, say who we'd send to
 * (RCPT TO), then hang up. Servers that accept every address (catch-all) or won't say give UNKNOWN.
 */
public final class MailboxCheck {

    /** CATCH_ALL: the company accepts mail for every address, so it doesn't bounce (but may not reach a person). */
    public enum Result { EXISTS, MISSING, CATCH_ALL, UNKNOWN }

    /** Answers already known (at most 20,000). UNKNOWN isn't kept: a network hiccup shouldn't stick till restart. */
    private static final Map<String, Result> CACHE = java.util.Collections.synchronizedMap(new java.util.LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Result> eldest) {
            return size() > 20_000;
        }
    });
    private static final int TIMEOUT_MS = 8000;

    private MailboxCheck() {
    }

    public static Result check(String email) {
        if (email == null || !email.contains("@")) return Result.MISSING;
        String key = email.strip().toLowerCase(Locale.ROOT);
        Result known = CACHE.get(key);
        if (known != null) return known;
        Result r = ask(key); // outside any lock: checks of other addresses don't wait for this one
        if (r != Result.UNKNOWN) CACHE.put(key, r);
        return r;
    }

    /** Several addresses at one company in one connection; also tells if the server accepts anything. */
    private static Result ask(String email) {
        String domain = email.substring(email.indexOf('@') + 1);
        for (String mx : mxHosts(domain)) {
            try (Socket s = new Socket()) {
                s.connect(new InetSocketAddress(mx, 25), TIMEOUT_MS);
                s.setSoTimeout(TIMEOUT_MS);
                var in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                OutputStream out = s.getOutputStream();
                if (reply(in) != 220) return Result.UNKNOWN;
                if (say(out, in, "EHLO localhost") != 250 && say(out, in, "HELO localhost") != 250) return Result.UNKNOWN;
                if (say(out, in, "MAIL FROM:<>") != 250) return Result.UNKNOWN;
                int real = say(out, in, "RCPT TO:<" + email + ">");
                int fake = say(out, in, "RCPT TO:<jp" + Long.toString(System.nanoTime(), 36) + "x@" + domain + ">");
                say(out, in, "QUIT");
                if (real == 550 || real == 551 || real == 553) return fake >= 500 || real != fake ? Result.MISSING : Result.UNKNOWN;
                if (real == 250 || real == 251) return fake >= 500 ? Result.EXISTS : (fake == 250 || fake == 251) ? Result.CATCH_ALL : Result.UNKNOWN;
                return Result.UNKNOWN;
            } catch (Exception e) {
                // try the next mail server
            }
        }
        return Result.UNKNOWN;
    }

    private static int say(OutputStream out, BufferedReader in, String line) throws java.io.IOException {
        out.write((line + "\r\n").getBytes(StandardCharsets.US_ASCII));
        out.flush();
        return reply(in);
    }

    private static int reply(BufferedReader in) throws java.io.IOException {
        String line;
        do {
            line = in.readLine();
            if (line == null) return -1;
        } while (line.length() > 3 && line.charAt(3) == '-');
        try {
            return Integer.parseInt(line.substring(0, 3));
        } catch (Exception e) {
            return -1;
        }
    }

    static List<String> mxHosts(String domain) {
        List<String[]> found = new ArrayList<>();
        try {
            var env = new Hashtable<String, String>();
            env.put("java.naming.factory.initial", "com.sun.jndi.dns.DnsContextFactory");
            env.put("com.sun.jndi.dns.timeout.initial", "2000");
            env.put("com.sun.jndi.dns.timeout.retries", "1");
            var ctx = new InitialDirContext(env);
            Attribute mx;
            try {
                mx = ctx.getAttributes(domain, new String[] { "MX" }).get("MX");
            } finally {
                ctx.close();
            }
            if (mx != null) {
                for (int i = 0; i < mx.size(); i++) {
                    String[] parts = mx.get(i).toString().trim().split("\\s+");
                    if (parts.length == 2) found.add(parts);
                }
            }
        } catch (Exception e) {
            return List.of();
        }
        found.sort((a, b) -> Integer.compare(Integer.parseInt(a[0]), Integer.parseInt(b[0])));
        return found.stream().map(p -> p[1].replaceAll("\\.$", "")).limit(2).toList();
    }
}
