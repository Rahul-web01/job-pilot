package com.jobpilot.apply;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.regex.Pattern;

/**
 * Whether a job posting is still open, checked with one quick page load before Chrome spends a tab on it.
 * Only a clear sign counts as closed (the page is gone, or it says the job is closed); anything unclear (a
 * robot check, a page built by scripts, a slow site) counts as open, so Chrome still tries it.
 */
public final class LiveCheck {

    public enum Result { OPEN, CLOSED, UNKNOWN }

    /** The same closed-job wording the Chrome extension recognises on the page. */
    static final Pattern CLOSED = Pattern.compile("(?i)no longer accepting applications|not accepting applications|"
            + "this job is no longer available|job (posting )?(has )?(expired|closed)|position (has been )?(filled|closed)|"
            + "job (you are looking for|you're looking for) (is no longer|doesn't exist|does not exist)|"
            + "this (job|position|role|posting|requisition) (is )?(no longer (open|active|available)|has been (closed|removed|filled))|"
            + "the job you requested (is no longer|was not found)|job not found");

    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8))
            .followRedirects(HttpClient.Redirect.NORMAL).build();

    private LiveCheck() {
    }

    public static Result check(String url) {
        if (url == null || !url.startsWith("http")) return Result.UNKNOWN;
        try {
            HttpResponse<String> r = HTTP.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(12))
                    .header("User-Agent", "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Safari/537.36")
                    .header("Accept", "text/html,application/json").GET().build(), HttpResponse.BodyHandlers.ofString());
            return judge(r.statusCode(), r.uri().toString(), r.body());
        } catch (IOException | IllegalArgumentException e) {
            return Result.UNKNOWN;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Result.UNKNOWN;
        }
    }

    static Result judge(int status, String finalUrl, String body) {
        if (status == 404 || status == 410) return Result.CLOSED;
        if (status != 200) return Result.UNKNOWN; // 403/429 robot checks, 5xx: let Chrome try
        // Greenhouse sends a closed job back to the company's board with ?error=true
        if (finalUrl != null && finalUrl.contains("greenhouse.io") && finalUrl.contains("error=true")) return Result.CLOSED;
        String head = body == null ? "" : body.substring(0, Math.min(body.length(), 300_000));
        String text = head.replaceAll("(?is)<script.*?</script>|<style.*?</style>", " ").replaceAll("<[^>]+>", " ");
        return CLOSED.matcher(text).find() ? Result.CLOSED : Result.OPEN;
    }
}
