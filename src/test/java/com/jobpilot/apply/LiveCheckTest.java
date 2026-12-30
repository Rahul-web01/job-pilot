package com.jobpilot.apply;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class LiveCheckTest {

    @Test
    void onlyClearSignsMeanClosed() {
        assertThat(LiveCheck.judge(404, "https://x.com/job/1", "")).isEqualTo(LiveCheck.Result.CLOSED);
        assertThat(LiveCheck.judge(200, "https://job-boards.greenhouse.io/acme?error=true", "<h1>Acme jobs</h1>")).isEqualTo(LiveCheck.Result.CLOSED);
        assertThat(LiveCheck.judge(200, "https://x.com/job/1", "<p>This job is no longer accepting applications.</p>")).isEqualTo(LiveCheck.Result.CLOSED);
        assertThat(LiveCheck.judge(200, "https://x.com/job/1", "<h1>Java Developer</h1><button>Apply</button>")).isEqualTo(LiveCheck.Result.OPEN);
        // wording inside a script (another job's template, a translation table) isn't the page saying so
        assertThat(LiveCheck.judge(200, "https://x.com/job/1", "<script>var t='Position filled';</script><h1>Apply</h1>")).isEqualTo(LiveCheck.Result.OPEN);
        assertThat(LiveCheck.judge(403, "https://x.com/job/1", "robot check")).isEqualTo(LiveCheck.Result.UNKNOWN);
    }
}
