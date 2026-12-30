package com.jobpilot.web;

import java.io.IOException;
import java.util.Locale;
import java.util.Set;

import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * JobPilot listens only on this computer, but any web page open in your browser can still send requests to
 * localhost. This filter stops two ways a web page could misuse that:
 * <ul>
 * <li>DNS rebinding: a page whose own address secretly points at 127.0.0.1 could read your details. Every request
 * must be addressed to localhost / 127.0.0.1 / [::1] by name, so such a page is refused.</li>
 * <li>Cross-site form posts: a page could submit a hidden form ("send all emails", "change profile"). Changes are
 * accepted only from JobPilot's own pages, the JobPilot extension, or tools without a browser (curl, scripts).</li>
 * </ul>
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class LocalOnlyFilter extends OncePerRequestFilter {

    private static final Set<String> LOCAL_HOSTS = Set.of("localhost", "127.0.0.1", "[::1]", "::1");
    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        if (!localHost(req.getHeader("Host"))) {
            res.sendError(421, "JobPilot only answers requests addressed to localhost");
            return;
        }
        if (!SAFE_METHODS.contains(req.getMethod().toUpperCase(Locale.ROOT))
                && !trustedOrigin(req.getHeader("Origin"), req.getHeader("Sec-Fetch-Site"))) {
            res.sendError(HttpServletResponse.SC_FORBIDDEN, "Changes are only accepted from JobPilot's own pages");
            return;
        }
        if ("extension".equals(req.getHeader("X-JobPilot"))) {
            lastExtensionCall = java.time.Instant.now(); // any call counts: the extension is alive and working
        }
        chain.doFilter(req, res);
    }

    private static volatile java.time.Instant lastExtensionCall;

    /** When the Chrome extension last called JobPilot (null: not since JobPilot started). */
    public static java.time.Instant lastExtensionCall() {
        return lastExtensionCall;
    }

    /** "localhost:8080", "127.0.0.1", "[::1]:8080"…; a missing Host (old HTTP/1.0 tools) is a local tool too. */
    static boolean localHost(String host) {
        if (host == null || host.isBlank()) {
            return true;
        }
        String h = host.strip().toLowerCase(Locale.ROOT);
        String name = h.startsWith("[") ? h.substring(0, h.indexOf(']') + 1) : h.replaceFirst(":\\d+$", "");
        return LOCAL_HOSTS.contains(name);
    }

    /**
     * Browsers say where a request comes from (Origin, Sec-Fetch-Site). JobPilot's own pages and the extension are
     * trusted; another site is not. A request with neither header comes from a tool, not a web page.
     */
    static boolean trustedOrigin(String origin, String fetchSite) {
        if (origin != null && !origin.isBlank() && !"null".equals(origin)) {
            String o = origin.strip().toLowerCase(Locale.ROOT);
            if (o.startsWith("chrome-extension://") || o.startsWith("moz-extension://")) {
                return true;
            }
            if (!o.startsWith("http://")) {
                return false;
            }
            return localHost(o.substring("http://".length()));
        }
        if ("null".equals(origin)) { // sandboxed frames and some redirects: only trust what Fetch Metadata vouches for
            return "same-origin".equals(fetchSite) || "none".equals(fetchSite);
        }
        return fetchSite == null || "same-origin".equals(fetchSite) || "none".equals(fetchSite);
    }
}
