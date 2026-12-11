package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Real PostgreSQL, public HTTP contract; background computation deliberately disabled. */
@SpringBootTest(properties = "app.analysis.enabled=false")
@ActiveProfiles("local")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "KYRSACH_INTEGRATION_TESTS", matches = "true")
class AnalysisContractTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    private final List<UUID> createdUsers = new ArrayList<>();
    record Session(UUID user, String bearer, String password) {}

    @AfterEach void cleanOnlyOurUsers() {
        for (UUID user : createdUsers) db.update("DELETE FROM users WHERE id = ?", user);
    }

    @Test void ownerIsolationConsentCancellationAndPagination() throws Exception {
        http.perform(get("/api/analyses")).andExpect(status().isUnauthorized());
        Session owner = register();
        Session stranger = register();
        consent(owner, true);
        String source = upload(owner, archive(6, "initial", 15)).path("source").path("id").asText();
        consent(owner, false);
        create(owner, source).andExpect(status().isForbidden());
        consent(owner, true);
        create(stranger, source).andExpect(status().isNotFound());
        JsonNode job = read(create(owner, source).andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("QUEUED"))
                .andExpect(jsonPath("$.datasetKind").value("synthetic"))
                .andExpect(jsonPath("$.attempts").value(0))
                .andExpect(jsonPath("$.result").isEmpty()).andReturn());
        String id = job.path("id").asText();
        for (String suffix : List.of("", "/export?format=json", "/export?format=csv")) {
            http.perform(get("/api/analyses/" + id + suffix).header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                    .andExpect(status().isNotFound());
        }
        http.perform(post("/api/analyses/" + id + "/cancel").header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                .andExpect(status().isNotFound());
        http.perform(get("/api/analyses").header(HttpHeaders.AUTHORIZATION, stranger.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        http.perform(get("/api/analyses").header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("size", "101"))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/analyses").header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("page", "-1"))
                .andExpect(status().isBadRequest());
        http.perform(get("/api/analyses").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].id").value(id)).andExpect(jsonPath("$.items[0].result").isEmpty());
        for (int attempt = 0; attempt < 2; attempt++) {
            http.perform(post("/api/analyses/" + id + "/cancel").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
        }
        assertThat(db.queryForObject("SELECT count(*) FROM analysis_results WHERE job_id = ?", Integer.class, UUID.fromString(id))).isZero();
    }

    @Test void completedReportsArePersistedOwnerOnlyAndExportSafeCsv() throws Exception {
        Session owner = register();
        Session stranger = register();
        consent(owner, true);
        String source = upload(owner, archive(5, "export", 10)).path("source").path("id").asText();
        String id = read(create(owner, source).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        String payload = """
                {"schemaVersion":1,"algorithmVersion":"1.0","jobId":"%s",
                 "sample":{"count":5,"textCount":5,"synthetic":true,"partial":false},
                 "overview":{"metrics":{}},"activity":[],"correlations":[],
                 "clusters":{"status":"available","selectedK":2,"silhouette":0.6,"items":[
                   {"index":0,"size":5,"terms":["=1+1","слово;с кавычкой"],"averageLikes":null}]},
                 "warnings":["@SUM(1)"]}
                """.formatted(id);
        db.update("INSERT INTO analysis_results(job_id,payload,created_at) VALUES (?, CAST(? AS jsonb), now())", UUID.fromString(id), payload);
        db.update("UPDATE analysis_jobs SET status='COMPLETED', source_name=?, started_at=now(), finished_at=now(), attempts=1 WHERE id=?",
                "=HYPERLINK(\"unsafe\"); источник", UUID.fromString(id));
        http.perform(get("/api/analyses/" + id).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result.jobId").value(id));
        http.perform(get("/api/analyses").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].result").isEmpty());
        http.perform(post("/api/analyses/" + id + "/cancel").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isConflict());
        http.perform(get("/api/analyses/" + id + "/export?format=json").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.CONTENT_DISPOSITION))
                .andExpect(jsonPath("$.id").value(id)).andExpect(jsonPath("$.result.jobId").value(id));
        MvcResult csv = http.perform(get("/api/analyses/" + id + "/export?format=csv").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(header().exists(HttpHeaders.CONTENT_DISPOSITION)).andReturn();
        String text = new String(csv.getResponse().getContentAsByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(text).contains("'=HYPERLINK", "'@SUM(1)", "'=1+1", "источник");
        http.perform(get("/api/analyses/" + id + "/export?format=pdf").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isBadRequest());
        for (String format : List.of("json", "csv")) http.perform(get("/api/analyses/" + id + "/export?format=" + format)
                .header(HttpHeaders.AUTHORIZATION, stranger.bearer())).andExpect(status().isNotFound());
    }

    @Test void validatesPeriodSchemaAndSampleCapsWithoutCreatingJobs() throws Exception {
        Session owner = register();
        consent(owner, true);
        String source = upload(owner, archive(6, "validation", 12)).path("source").path("id").asText();
        List<String> invalid = List.of(
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":1}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":9}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":true}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":2.5}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":5,\"from\":\"2026-01-03T00:00:00Z\",\"to\":\"2026-01-02T00:00:00Z\"}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":5,\"from\":\"2026-01-01T00:00:00\"}",
                "{\"sourceId\":\"" + source + "\",\"maxClusters\":5,\"unexpected\":true}");
        for (String body : invalid) request(owner, body).andExpect(status().isBadRequest());
        request(owner, "{\"sourceId\":\"" + source + "\",\"maxClusters\":5,\"from\":\"2030-01-01T00:00:00Z\"}")
                .andExpect(status().isBadRequest());
        String tooMany = upload(owner, archive(1001, "too-many", 1)).path("source").path("id").asText();
        assertThat(create(owner, tooMany).andReturn().getResponse().getStatus()).isIn(400, 413);
        String tooLong = upload(owner, archive(41, "too-long", 49_000)).path("source").path("id").asText();
        assertThat(create(owner, tooLong).andReturn().getResponse().getStatus()).isIn(400, 413);
        assertThat(db.queryForObject("SELECT count(*) FROM analysis_jobs WHERE user_id = ?", Integer.class, owner.user())).isZero();
    }

    @Test void snapshotsSelectedPeriodAndDoesNotMutateWhenSourceIsReimported() throws Exception {
        Session owner = register();
        consent(owner, true);
        String archive = archive(6, "snapshot", 18);
        String source = upload(owner, archive).path("source").path("id").asText();
        String body = "{\"sourceId\":\"" + source + "\",\"maxClusters\":3,\"from\":\"2026-01-02T00:00:00Z\",\"to\":\"2026-01-04T00:00:00Z\"}";
        String id = read(request(owner, body).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        String before = db.queryForObject("SELECT input_json::text FROM analysis_jobs WHERE id = ?", String.class, UUID.fromString(id));
        JsonNode snapshot = json.readTree(before);
        assertThat(snapshot.path("posts")).hasSize(2);
        assertThat(snapshot.path("posts").findValuesAsText("publishedAt"))
                .containsExactlyInAnyOrder("2026-01-02T00:00:00Z", "2026-01-03T00:00:00Z");
        assertThat(snapshot.path("parameters").path("seed").asInt()).isEqualTo(42);
        upload(owner, archive.replace("\"likes\":0", "\"likes\":999").replace("2030-02-01", "2030-03-01"));
        assertThat(db.queryForObject("SELECT likes FROM publications WHERE source_id=? AND external_id='synthetic-0'", Long.class, UUID.fromString(source))).isEqualTo(999L);
        assertThat(db.queryForObject("SELECT input_json::text FROM analysis_jobs WHERE id = ?", String.class, UUID.fromString(id))).isEqualTo(before);
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE job_id = ?", Integer.class, UUID.fromString(id))).isEqualTo(1);
        consent(owner, false);
        consent(owner, true);
        http.perform(get("/api/analyses/" + id).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test void acceptsExactPostAndTextCapsWithoutSilentlySampling() throws Exception {
        Session owner=register(); consent(owner,true);
        String maxPosts=upload(owner,archive(1000,"exact-post-cap",1)).path("source").path("id").asText();
        String postJob=read(create(owner,maxPosts).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        assertThat(db.queryForObject("SELECT jsonb_array_length(input_json->'posts') FROM analysis_jobs WHERE id=?",Integer.class,UUID.fromString(postJob))).isEqualTo(1000);
        String maxText=upload(owner,archive(40,"exact-text-cap",50_000)).path("source").path("id").asText();
        String textJob=read(create(owner,maxText).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        JsonNode snapshot=json.readTree(db.queryForObject("SELECT input_json::text FROM analysis_jobs WHERE id=?",String.class,UUID.fromString(textJob)));
        long length=0;
        for(JsonNode post:snapshot.path("posts")) length+=post.path("text").asText().length();
        assertThat(length).isEqualTo(2_000_000);
    }

    @Test void rejectsDuplicateJobRequestKeysWithoutCreatingWork() throws Exception {
        Session owner=register(); consent(owner,true);
        String source=upload(owner,archive(5,"duplicate-request-keys",10)).path("source").path("id").asText();
        request(owner,"{\"sourceId\":\""+source+"\",\"maxClusters\":5,\"maxClusters\":3}")
                .andExpect(status().isBadRequest());
        request(owner,"{\"sourceId\":\""+source+"\",\"sourceId\":\""+source+"\",\"maxClusters\":5}")
                .andExpect(status().isBadRequest());
        assertThat(db.queryForObject("SELECT count(*) FROM analysis_jobs WHERE user_id=?",Integer.class,owner.user())).isZero();
    }

    @Test void boundsJobAndAccountDeletionBodiesBeforeSchemaValidation() throws Exception {
        Session owner=register(); consent(owner,true);
        String source=upload(owner,archive(5,"request-byte-cap",10)).path("source").path("id").asText();
        request(owner,json.writeValueAsString(Map.of("sourceId",source,"maxClusters",5,"unexpected","x".repeat(8192))))
                .andExpect(status().isPayloadTooLarge());
        http.perform(delete("/api/me").header(HttpHeaders.AUTHORIZATION,owner.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("password","x".repeat(8192)))))
                .andExpect(status().isPayloadTooLarge());
        assertThat(db.queryForObject("SELECT count(*) FROM analysis_jobs WHERE user_id=?",Integer.class,owner.user())).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM users WHERE id=?",Integer.class,owner.user())).isEqualTo(1);
    }

    @Test void deletionRequiresPasswordAndCascadesJobsResultsSourcesAndSessions() throws Exception {
        Session owner = register();
        Session untouched = register();
        consent(owner, true);
        String source = upload(owner, archive(5, "deletion", 10)).path("source").path("id").asText();
        String id = read(create(owner, source).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        db.update("INSERT INTO analysis_results(job_id,payload,created_at) VALUES (?, CAST(? AS jsonb), now())", UUID.fromString(id), "{}");
        http.perform(delete("/api/me").header(HttpHeaders.AUTHORIZATION, owner.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"password\":\"incorrect-password\"}")).andExpect(status().isBadRequest());
        assertThat(db.queryForObject("SELECT count(*) FROM users WHERE id = ?", Integer.class, owner.user())).isEqualTo(1);
        http.perform(delete("/api/me").header(HttpHeaders.AUTHORIZATION, owner.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("password", owner.password())))).andExpect(status().isNoContent());
        for (String table : List.of("refresh_sessions", "consents", "user_roles", "data_sources", "analysis_jobs")) {
            assertThat(db.queryForObject("SELECT count(*) FROM " + table + " WHERE user_id = ?", Integer.class, owner.user())).as(table).isZero();
        }
        assertThat(db.queryForObject("SELECT count(*) FROM analysis_results WHERE job_id = ?", Integer.class, UUID.fromString(id))).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE job_id = ?", Integer.class, UUID.fromString(id))).isZero();
        assertThat(db.queryForObject("SELECT count(*) FROM publications WHERE source_id = ?", Integer.class, UUID.fromString(source))).isZero();
        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, owner.bearer())).andExpect(status().isUnauthorized());
        http.perform(get("/api/me").header(HttpHeaders.AUTHORIZATION, untouched.bearer())).andExpect(status().isOk());
    }

    @Test void sourceDeletionRemovesOutstandingJobsAndSnapshotData() throws Exception {
        Session owner = register();
        consent(owner, true);
        String source = upload(owner, archive(5, "source-delete", 10)).path("source").path("id").asText();
        String id = read(create(owner, source).andExpect(status().isAccepted()).andReturn()).path("id").asText();
        http.perform(delete("/api/sources/" + source).header(HttpHeaders.AUTHORIZATION, owner.bearer())).andExpect(status().isNoContent());
        http.perform(get("/api/analyses/" + id).header(HttpHeaders.AUTHORIZATION, owner.bearer())).andExpect(status().isNotFound());
        assertThat(db.queryForObject("SELECT count(*) FROM outbox_events WHERE job_id = ?", Integer.class, UUID.fromString(id))).isZero();
    }

    private Session register() throws Exception {
        String password = UUID.randomUUID().toString();
        JsonNode value = read(http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of(
                "email", "analysis-contract-" + UUID.randomUUID() + "@example.test", "password", password, "displayName", "Искусственный тест"))))
                .andExpect(status().isCreated()).andReturn());
        UUID user = UUID.fromString(value.path("user").path("id").asText());
        createdUsers.add(user);
        return new Session(user, "Bearer " + value.path("accessToken").asText(), password);
    }
    private void consent(Session user, boolean granted) throws Exception {
        http.perform(put("/api/consents/DATA_ANALYSIS").header(HttpHeaders.AUTHORIZATION, user.bearer()).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(Map.of("granted", granted)))).andExpect(status().isOk());
    }
    private ResultActions create(Session user, String source) throws Exception {
        return request(user, json.writeValueAsString(Map.of("sourceId", source, "maxClusters", 5)));
    }
    private ResultActions request(Session user, String body) throws Exception {
        return http.perform(post("/api/analyses").header(HttpHeaders.AUTHORIZATION, user.bearer()).contentType(MediaType.APPLICATION_JSON).content(body));
    }
    private JsonNode upload(Session user, String body) throws Exception {
        return read(http.perform(post("/api/sources/import").header(HttpHeaders.AUTHORIZATION, user.bearer()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk()).andReturn());
    }
    private JsonNode read(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsByteArray()); }
    private String archive(int count, String profile, int textLength) throws Exception {
        ObjectNode value = json.createObjectNode();
        value.put("schemaVersion", 1).put("datasetKind", "synthetic");
        value.putObject("origin").put("platform", "archive").put("authority", "local").put("profileExternalId", profile);
        var posts = value.putArray("posts");
        for (int i = 0; i < count; i++) {
            var post = posts.addObject();
            post.put("externalId", "synthetic-" + i).put("publishedAt", Instant.parse("2026-01-01T00:00:00Z").plusSeconds(i * 86400L).toString())
                    .put("text", "a".repeat(textLength)).putNull("language").put("metricsObservedAt", "2030-02-01T00:00:00Z");
            post.putArray("hashtags");
            post.putObject("metrics").put("likes", i).putNull("replies").put("reposts", 0);
        }
        return json.writeValueAsString(value);
    }
}
