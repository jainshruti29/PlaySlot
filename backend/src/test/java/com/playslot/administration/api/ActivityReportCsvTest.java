package com.playslot.administration.api;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ActivityReportCsvTest {
    @Test
    void protectsSpreadsheetCellsAndEscapesCsvSyntax() {
        for (String label : new String[]{"=1", " +1", "\u200b-1", "\u00a0@value", "＝1", "\ttext", "\rtext", "\ntext"}) {
            assertThat(ActivityReportCsv.cell(label)).isEqualTo("\"'" + label + "\"");
        }
        assertThat(ActivityReportCsv.cell("Court, \"North\"\nWing")).isEqualTo("\"Court, \"\"North\"\"\nWing\"");
    }
}
