package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

class ReportExportTest {
    @Test
    void neutralizesFormulaPrefixesEvenWhenCellsContainNewlines() throws Exception {
        var json = new ObjectMapper();
        var report = json.createObjectNode();
        report.putArray("warnings").add("  =SUM(1,\n2)");
        String csv = ReportExport.csv("=1+1\n", report);
        assertThat(csv).contains("\"'=1+1\n\"", "\"'  =SUM(1,\n2)\"");
    }
    @Test
    void exportsUnicodeWithoutAllowingSpreadsheetFormulasOrBrokenQuotedCells() throws Exception {
        var result = new ObjectMapper().readTree("""
                {"algorithmVersion":"1.0","sample":{"count":5,"synthetic":true,"partial":false},
                 "overview":{"metrics":{}},"activity":[],"correlations":[],
                 "clusters":{"items":[{"index":0,"size":5,"terms":["=1+1","слово;с кавычкой\""],"averageLikes":null}]},
                 "warnings":["@SUM(1)"]}
                """.replace("кавычкой\"", "кавычкой\\\""));
        String csv = ReportExport.csv("=HYPERLINK(\"unsafe\"); источник", result);
        assertThat(csv).startsWith("\ufeff");
        assertThat(csv).contains("'=HYPERLINK", "'@SUM(1)", "'=1+1", "источник", "слово;с кавычкой");
        assertThat(csv).contains("\"\"unsafe\"\"");
    }
}
