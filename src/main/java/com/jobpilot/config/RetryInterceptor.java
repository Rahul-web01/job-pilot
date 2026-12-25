package com.jobpilot.config;

import java.io.IOException;
import java.time.Duration;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpRequest;
import org.springframework.http.client.ClientHttpRequestExecution;
import org.springframework.http.client.ClientHttpRequestInterceptor;
import org.springframework.http.client.ClientHttpResponse;

/**
 * Retries network calls that failed for a temporary reason (connection error, 429 Too Many Requests, 502/503/504)
 * with exponential backoff: 0.5 s, 1 s, 2 s. A Retry-After header is honoured up to 5 s. Other errors are not retried.
 */
public class RetryInterceptor implements ClientHttpRequestInterceptor {

    private static final Logger log = LoggerFactory.getLogger(RetryInterceptor.class);
    static final int ATTEMPTS = 4;
    static final Duration FIRST_WAIT = Duration.ofMillis(500);
    private static final Set<Integer> TEMPORARY = Set.of(429, 502, 503, 504);

    @Override
    public ClientHttpResponse intercept(HttpRequest request, byte[] body, ClientHttpRequestExecution execution) throws IOException {
        long wait = FIRST_WAIT.toMillis();
        for (int attempt = 1;; attempt++) {
            try {
                ClientHttpResponse response = execution.execute(request, body);
                int status = response.getStatusCode().value();
                if (!TEMPORARY.contains(status) || attempt == ATTEMPTS) {
                    return response;
                }
                long retryAfter = retryAfterMillis(response.getHeaders().getFirst("Retry-After"));
                response.close();
                sleep(retryAfter > 0 ? Math.min(retryAfter, 5000) : wait);
            } catch (IOException e) {
                if (attempt == ATTEMPTS) {
                    throw e;
                }
                log.debug("{} {} failed ({}), retrying", request.getMethod(), request.getURI().getHost(), e.getMessage());
                sleep(wait);
            }
            wait *= 2;
        }
    }

    static long retryAfterMillis(String header) {
        if (header == null || !header.strip().matches("\\d{1,4}")) {
            return 0;
        }
        return Long.parseLong(header.strip()) * 1000;
    }

    private static void sleep(long millis) throws IOException {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("interrupted while waiting to retry", e);
        }
    }
}
