package com.jobpilot.outreach;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

class DomainsByNameTest {

    @Test
    void sameCompanyNameOnlyAfterLegalWords() {
        assertEquals("krisinfotech", Domains.bareName("KRIS INFO TECH Pvt. Ltd."));
        assertEquals("krisinfotech", Domains.bareName("Kris Infotech"));
        assertNotEquals(Domains.bareName("Kris"), Domains.bareName("Kris Infotech"));
        assertEquals("tcs", Domains.bareName("TCS India Private Limited"));
    }
}
