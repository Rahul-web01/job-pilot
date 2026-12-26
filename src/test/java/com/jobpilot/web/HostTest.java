package com.jobpilot.web;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class HostTest {
    @Test
    void readsHostWithoutWww() {
        assertThat(AutoSender.host("https://www.glassdoor.co.in/Job/x")).isEqualTo("glassdoor.co.in");
        assertThat(AutoSender.host("not a url")).isNull();
        assertThat(AutoSender.host(null)).isNull();
    }
}
