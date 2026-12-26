package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class AtsProberTest {
    @Test
    void guessesBoardNamesFromWebsiteAndCompanyName() {
        assertThat(AtsProber.slugs("Razorpay Software Private Limited", "razorpay.com")).containsExactly("razorpay");
        assertThat(AtsProber.slugs("Drip Capital", "www.dripcapital.com")).containsExactly("dripcapital", "drip-capital");
    }
}
