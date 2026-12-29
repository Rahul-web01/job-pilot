package com.jobpilot.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LocalOnlyFilterTest {

    @Test
    void onlyLocalHostNames() {
        assertTrue(LocalOnlyFilter.localHost("localhost:8080"));
        assertTrue(LocalOnlyFilter.localHost("127.0.0.1"));
        assertTrue(LocalOnlyFilter.localHost("[::1]:8080"));
        assertFalse(LocalOnlyFilter.localHost("evil.example:8080")); // DNS rebinding
        assertFalse(LocalOnlyFilter.localHost("localhost.evil.example"));
    }

    @Test
    void changesOnlyFromOwnPagesExtensionOrTools() {
        assertTrue(LocalOnlyFilter.trustedOrigin("http://localhost:8080", "same-origin"));
        assertTrue(LocalOnlyFilter.trustedOrigin("chrome-extension://abcdef", "none"));
        assertTrue(LocalOnlyFilter.trustedOrigin(null, null)); // curl, scripts
        assertFalse(LocalOnlyFilter.trustedOrigin("https://evil.example", "cross-site"));
        assertFalse(LocalOnlyFilter.trustedOrigin(null, "cross-site"));
        assertFalse(LocalOnlyFilter.trustedOrigin("null", "cross-site"));
    }

    @Test
    void refusesCrossSitePostAndRebindingHost() throws Exception {
        var f = new LocalOnlyFilter();
        var post = new MockHttpServletRequest("POST", "/outreach/send-all");
        post.addHeader("Host", "localhost:8080");
        post.addHeader("Origin", "https://evil.example");
        var res = new MockHttpServletResponse();
        f.doFilter(post, res, new MockFilterChain());
        assertEquals(403, res.getStatus());

        var get = new MockHttpServletRequest("GET", "/profile");
        get.addHeader("Host", "attacker.example:8080");
        res = new MockHttpServletResponse();
        f.doFilter(get, res, new MockFilterChain());
        assertEquals(421, res.getStatus());

        var ok = new MockHttpServletRequest("POST", "/apply/all");
        ok.addHeader("Host", "localhost:8080");
        ok.addHeader("Origin", "http://localhost:8080");
        res = new MockHttpServletResponse();
        var chain = new MockFilterChain();
        f.doFilter(ok, res, chain);
        assertEquals(200, res.getStatus());
        assertTrue(chain.getRequest() != null);
    }
}
