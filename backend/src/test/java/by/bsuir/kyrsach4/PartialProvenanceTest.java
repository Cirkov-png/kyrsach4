package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Synthetic contract fixtures only; no HTTP server, database, broker or model fitting. */
class PartialProvenanceTest {
    private final ObjectMapper json = new ObjectMapper();
    private final UUID job = UUID.fromString("12345678-1234-4234-8234-123456789abc");

    @Test
    void archiveV1HasNoCoverageFieldAndRejectsAnAddedPartialProperty() throws Exception {
        String archive = Files.readString(Path.of("../docs/data/fixtures/archive.valid.synthetic.json"));
        var decoder = new ArchiveDecoder(json);
        assertThat(decoder.decode(stream(archive), false).partial()).isFalse();
        for (boolean flag : new boolean[] {false, true}) {
            ObjectNode altered = (ObjectNode) json.readTree(archive);
            altered.put("partial", flag);
            assertThatThrownBy(() -> decoder.decode(stream(altered.toString()), false))
                    .isInstanceOfSatisfying(ResponseStatusException.class,
                            error -> assertThat(error.getStatusCode().value()).isEqualTo(400));
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void acceptsPartialMatchingTheImmutableSnapshot(boolean partial) throws Exception {
        assertThat(AnalysisResultValidator.valid(report(partial), claim(partial))).isTrue();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void rejectsPartialContradictingTheImmutableSnapshot(boolean partial) throws Exception {
        assertThat(AnalysisResultValidator.valid(report(!partial), claim(partial))).isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void workerClaimUsesThePersistedJobFlag(boolean partial) throws Exception {
        UUID user = UUID.randomUUID();
        var jobs = mock(AnalysisRepository.class);
        var users = mock(UserRepository.class);
        var consents = mock(ConsentRepository.class);
        Instant consentAt = Instant.parse("2026-01-01T10:00:00Z");
        var consent = new ConsentPreference();
        consent.granted = true;
        consent.updatedAt = consentAt;
        var storedJob = new AnalysisData.Job(job, UUID.randomUUID(), "Synthetic fixture", "archive",
                "synthetic", partial, AnalysisData.Status.QUEUED, consentAt, null, null, 0,
                null, null, 5, null, null);
        String input = "{\"source\":{\"partial\":" + partial + "},\"posts\":[{}]}";
        when(jobs.owner(job)).thenReturn(user);
        when(users.lockById(user)).thenReturn(Optional.of(mock(UserAccount.class)));
        when(jobs.lock(user, job)).thenReturn(storedJob);
        when(jobs.ready(job)).thenReturn(true);
        when(consents.findByUserIdAndPurpose(user, ConsentPreference.Purpose.DATA_ANALYSIS))
                .thenReturn(Optional.of(consent));
        when(jobs.consentAt(job)).thenReturn(consentAt);
        when(jobs.input(job)).thenReturn(input);
        when(jobs.parse(input)).thenReturn(json.readTree(input));
        var service = new AnalysisService(jobs, mock(CatalogStore.class), users, consents,
                mock(AuditRepository.class), json);

        var claim = service.claim(job);

        assertThat(claim).isNotNull();
        assertThat(claim.partial()).isEqualTo(partial);
        assertThat(claim.input()).isEqualTo(input);
        assertThat(claim.sampleCount()).isEqualTo(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void csvAndJsonKeepTheStoredPartialFlag(boolean partial) throws Exception {
        JsonNode report = report(partial);
        assertThat(ReportExport.csv("Synthetic fixture", report))
                .contains("\"Выборка\";\"partial\";\"" + partial + "\"");
        var storedJob = new AnalysisData.Job(job, UUID.randomUUID(), "Synthetic fixture", "archive",
                "synthetic", partial, AnalysisData.Status.COMPLETED, null, null, null, 1,
                null, null, 5, null, report);
        var repository = new AnalysisRepository(mock(org.springframework.jdbc.core.JdbcTemplate.class), json);
        JsonNode exported = json.readTree(repository.encode(storedJob));
        assertThat(exported.path("partial").booleanValue()).isEqualTo(partial);
        assertThat(exported.path("result").path("sample").path("partial").booleanValue()).isEqualTo(partial);
    }

    private AnalysisData.Claim claim(boolean partial) {
        String input = "{\"source\":{\"partial\":" + partial + "}}";
        return new AnalysisData.Claim(job, UUID.randomUUID(), UUID.randomUUID(), input, 1, partial);
    }

    private JsonNode report(boolean partial) throws Exception {
        return json.readTree("""
                {"schemaVersion":1,"algorithmVersion":"1.0","jobId":"%s",
                "sample":{"count":1,"textCount":1,"metricsAvailable":{"likes":1,"replies":0,"reposts":1},
                "from":"2026-01-01T10:00:00Z","to":"2026-01-01T10:00:00Z","synthetic":true,"partial":%s},
                "overview":{"averageTextLength":12.0,"medianTextLength":12.0,"postsPerDay":1.0,"metrics":{
                "likes":{"total":"2","available":1,"mean":2.0},"replies":{"total":"0","available":0,"mean":null},
                "reposts":{"total":"0","available":1,"mean":0.0}}},
                "activity":[{"date":"2026-01-01","count":1,"likes":"2","replies":null,"reposts":"0"}],
                "correlations":[],"clusters":{"status":"insufficient_data","silhouette":null,"selectedK":null,"items":[]},
                "warnings":["Synthetic contract fixture only"]}
                """.formatted(job, partial));
    }

    private static ByteArrayInputStream stream(String value) {
        return new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8));
    }
}
