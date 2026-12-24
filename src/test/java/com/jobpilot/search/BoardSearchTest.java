package com.jobpilot.search;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

import com.jobpilot.profile.Profile;

class BoardSearchTest {

    @Test
    void searchesEachSiteForEachLineAndOnlyWhenDue() {
        Profile p = new Profile();
        p.setBoardSearches("java developer\nSDE intern");
        BoardSearch b = new BoardSearch();
        var all = BoardSearch.searches(p);
        assertThat(all).extracting(BoardSearch.Search::board).containsOnly("linkedin", "naukri", "wellfound", "hiringcafe", "google", "indeed", "foundit", "timesjobs", "hirist", "freshersworld", "instahyre", "glassdoor");
        assertThat(all).extracting(BoardSearch.Search::url)
                .contains("https://www.naukri.com/sde-intern-jobs?experience=0&jobAge=7")
                .anyMatch(u -> u.startsWith("https://www.linkedin.com/jobs/search/?keywords=java+developer&location=India"));
        // handed out a few at a time, each once
        java.util.List<BoardSearch.Search> got = new java.util.ArrayList<>();
        for (var chunk = b.due(p); !chunk.isEmpty(); chunk = b.due(p)) {
            assertThat(chunk.size()).isLessThanOrEqualTo(BoardSearch.CHUNK);
            got.addAll(chunk);
        }
        assertThat(got).isEqualTo(all);
        assertThat(b.due(p)).isEmpty(); // not again right away
        b.want();
        assertThat(b.due(p)).hasSize(BoardSearch.CHUNK);
    }

    @Test
    void focusPlacesGetTheirOwnSearchesFirst() {
        Profile p = new Profile();
        p.setBoardSearches("java developer");
        p.setFocusPlaces("hyderabad");
        var all = BoardSearch.searches(p);
        assertThat(all.get(0).url()).contains("geoId=105556991").contains("Hyderabad".toLowerCase());
        assertThat(all).extracting(BoardSearch.Search::url).contains("https://www.naukri.com/java-developer-jobs-in-hyderabad?experience=0&jobAge=7");
    }
}
