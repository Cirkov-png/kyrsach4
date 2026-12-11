package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

class CoverageCompatibilityTest {
    @Test
    void jsonAddsUnknownCoverageWithoutChangingLegacyFlagOrSavedResult() {
        var json = new ObjectMapper();
        var saved = json.createObjectNode();
        saved.putObject("sample").put("partial", false);
        var original = saved.deepCopy();
        var job = new AnalysisData.Job(UUID.randomUUID(), UUID.randomUUID(), "legacy", "archive",
                "personal", false, AnalysisData.Status.COMPLETED, null, null, null, 1,
                null, null, 5, null, saved);
        var exported = json.valueToTree(job);
        assertThat(exported.path("coverage").asText()).isEqualTo("UNKNOWN");
        assertThat(exported.path("partial").asBoolean()).isFalse();
        assertThat(exported.path("result")).isEqualTo(original);
        assertThat(saved).isEqualTo(original);
    }

    @Test
    void knownPartialCoverageAndLegacyMissingFlagAreExplicitInCsv() throws Exception {
        var json = new ObjectMapper();
        for (String sample : new String[]{"{}", "{\"partial\":false}"}) {
            var report = json.readTree("{\"sample\":" + sample + "}");
            assertThat(ReportExport.csv("legacy", report)).contains("UNKNOWN", "Полнота источника неизвестна");
        }
        var report = json.readTree("{\"sample\":{\"partial\":true}}");
        assertThat(ReportExport.csv("partial", report)).contains("PARTIAL", "Неполная выборка");
        var job = new AnalysisData.Job(null, null, "partial", "archive", "personal", true,
                AnalysisData.Status.QUEUED, null, null, null, 0, null, null, 5, null, null);
        assertThat(json.valueToTree(job).path("coverage").asText()).isEqualTo("PARTIAL");
    }
}
