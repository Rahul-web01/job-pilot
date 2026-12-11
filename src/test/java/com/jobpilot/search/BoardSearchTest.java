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
        var first = b.due(p);
        assertThat(first).extracting(BoardSearch.Search::board).containsOnly("linkedin", "naukri", "wellfound", "hiringcafe");
        assertThat(first).extracting(BoardSearch.Search::url)
                .contains("https://www.naukri.com/sde-intern-jobs?experience=0&jobAge=7")
                .anyMatch(u -> u.startsWith("https://www.linkedin.com/jobs/search/?keywords=java+developer&location=India"));
        assertThat(b.due(p)).isEmpty(); // not again right away
        b.want();
        assertThat(b.due(p)).hasSize(first.size());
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
