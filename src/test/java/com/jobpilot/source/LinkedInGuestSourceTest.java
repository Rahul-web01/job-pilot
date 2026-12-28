package com.jobpilot.source;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;

class LinkedInGuestSourceTest {

    @Test
    void readsCardsAndLeavesOutEasyApply() {
        var d = Jsoup.parse("<li><div data-entity-urn=\"urn:li:jobPosting:4505572567\"><h3 class=\"base-search-card__title\"> Full Stack Developer (Fresher) </h3>"
                + "<h4 class=\"base-search-card__subtitle\"><a>MailerMen</a></h4><span class=\"job-search-card__location\">Indore, India</span>"
                + "<time datetime=\"2026-12-28\"></time></div></li>");
        var c = LinkedInGuestSource.cards(d).get(0);
        assertEquals("4505572567", c.id());
        assertEquals("Full Stack Developer (Fresher)", c.title());
        assertEquals("MailerMen", c.company());
        assertEquals("2026-12-28", c.date());
        assertTrue(LinkedInGuestSource.offsite(Jsoup.parse("<svg class=\"apply-button__offsite-apply-icon-svg\"></svg>")));
        assertFalse(LinkedInGuestSource.offsite(Jsoup.parse("<button class=\"apply-button\">Easy Apply</button>")));
    }
}
