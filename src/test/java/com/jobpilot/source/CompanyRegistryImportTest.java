package com.jobpilot.source;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

class CompanyRegistryImportTest {

    @Test
    void readsRowsAndSkipsEuBoards() {
        String nd = "{\"ats\":\"greenhouse\",\"region\":\"us\",\"board\":\"vercel\",\"careers_url\":\"x\",\"name\":\"Vercel\"}\n"
                + "{\"ats\":\"greenhouse\",\"region\":\"eu\",\"board\":\"deepl\",\"careers_url\":\"x\",\"name\":\"DeepL\"}\n"
                + "{\"ats\":\"ashby\",\"board\":\"AlephAlpha\",\"careers_url\":\"x\",\"name\":\"Aleph\"}\n";
        var rows = CompanyRegistryImport.rows(nd);
        assertThat(rows).hasSize(2);
        assertThat(rows.get(1)).containsExactly("ashby", "AlephAlpha");
    }

    @Test
    void rechecksBoardsWithoutIndiaJobsAfterAMonth() {
        LocalDate today = LocalDate.of(2026, 12, 30);
        assertThat(CompanyRegistryImport.due(null, today)).isTrue();
        assertThat(CompanyRegistryImport.due("2026-12-01 india", today)).isFalse();
        assertThat(CompanyRegistryImport.due("2026-12-20 none", today)).isFalse();
        assertThat(CompanyRegistryImport.due("2026-11-01 none", today)).isTrue();
        assertThat(CompanyRegistryImport.INDIA.matcher("Bengaluru, Karnataka").find()).isTrue();
        assertThat(CompanyRegistryImport.INDIA.matcher("Mumbai").find()).isFalse();
    }
}
