package com.jobpilot.config;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class RetryInterceptorTest {
    @Test
    void readsRetryAfterSeconds() {
        assertThat(RetryInterceptor.retryAfterMillis("3")).isEqualTo(3000);
        assertThat(RetryInterceptor.retryAfterMillis("Wed, 21 Oct 2026 07:28:00 GMT")).isZero();
        assertThat(RetryInterceptor.retryAfterMillis(null)).isZero();
    }
}
