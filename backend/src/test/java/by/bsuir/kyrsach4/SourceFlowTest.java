package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.ConsentPreference.Purpose;
import by.bsuir.kyrsach4.connector.ConnectorException;
import by.bsuir.kyrsach4.connector.PlatformConnector;
import by.bsuir.kyrsach4.connector.PlatformConnector.Feed;
import by.bsuir.kyrsach4.connector.PlatformConnector.Post;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.server.ResponseStatusException;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.analysis.enabled=false")
@ActiveProfiles("local")
@AutoConfigureMockMvc
@EnabledIfEnvironmentVariable(named = "KYRSACH_INTEGRATION_TESTS", matches = "true")
class SourceFlowTest {
    private static final String SOURCES = "/api/sources";
    private static final Path FIXTURES = Path.of("..", "docs", "data", "fixtures");
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired JdbcTemplate db;
    @Autowired ArchiveDecoder archives;
    @Autowired ConsentService consents;
    @Autowired CatalogStore catalog;

    record Session(UUID user, String bearer) {}

    @Test
    void importsArchivesExactlyOnceAndListsFilteredPublicationsWithSummary() throws Exception {
        Session owner = register();
        Session other = register();
        String archive = Files.readString(FIXTURES.resolve("archive.valid.synthetic.json"));
        String invalid = Files.readString(FIXTURES.resolve("archive.invalid.synthetic.json"));

        upload(owner, archive, false).andExpect(status().isForbidden());
        consents.update(owner.user(), Purpose.DATA_ANALYSIS, true);
        upload(owner, invalid, false).andExpect(status().isBadRequest());
        upload(owner, archive + "{}", false).andExpect(status().isBadRequest());
        String duplicates = archive.replace("demo-2", "demo-1");
        upload(owner, duplicates, false).andExpect(status().isBadRequest());
        upload(owner, archive.replace("+03:00", ""), false).andExpect(status().isBadRequest());
        upload(owner, archive.replace("2026-11-02T08:00:00Z", "2026-10-12T08:00:00Z"), false)
                .andExpect(status().isBadRequest());
        http.perform(get(SOURCES).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));

        MvcResult saved = upload(owner, archive, false).andExpect(status().isOk())
                .andExpect(jsonPath("$.source.kind").value("ARCHIVE"))
                .andExpect(jsonPath("$.source.datasetKind").value("synthetic"))
                .andExpect(jsonPath("$.inserted").value(2)).andReturn();
        String id = read(saved).path("source").path("id").asText();
        upload(owner, archive, false).andExpect(status().isOk()).andExpect(jsonPath("$.source.id").value(id))
                .andExpect(jsonPath("$.inserted").value(0)).andExpect(jsonPath("$.unchanged").value(2));
        String newer = archive.replace("2026-11-02T08:00:00Z", "2026-11-03T08:00:00Z")
                .replace("\"likes\": 0", "\"likes\": 3");
        upload(owner, newer, false).andExpect(status().isOk()).andExpect(jsonPath("$.updated").value(1));
        upload(owner, archive, false).andExpect(status().isOk()).andExpect(jsonPath("$.unchanged").value(2));

        String posts = SOURCES + "/" + id + "/posts";
        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("size", "1").param("page", "0"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].externalId").value("demo-2"));
        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("size", "1").param("page", "1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].externalId").value("demo-1"));
        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("sort", "likes"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].externalId").value("demo-1"))
                .andExpect(jsonPath("$.items[0].metrics.likes").value(3))
                .andExpect(jsonPath("$.items[0].hashtags.length()").value(0));
        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("q", "учебная"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, owner.bearer())
                        .param("from", "2026-11-01T06:15:00Z").param("to", "2026-11-01T08:30:00Z"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        String summary = SOURCES + "/" + id + "/summary";
        http.perform(get(summary).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.postCount").value(2))
                .andExpect(jsonPath("$.textPostCount").value(1)).andExpect(jsonPath("$.likes.total").value("3"))
                .andExpect(jsonPath("$.likes.available").value(1)).andExpect(jsonPath("$.replies.available").value(0));
        http.perform(get(summary).header(HttpHeaders.AUTHORIZATION, owner.bearer()).param("q", "不存在"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.postCount").value(0));

        http.perform(get(posts).header(HttpHeaders.AUTHORIZATION, other.bearer())).andExpect(status().isNotFound());
        http.perform(delete(SOURCES + "/" + id).header(HttpHeaders.AUTHORIZATION, other.bearer()))
                .andExpect(status().isNotFound());
        consents.update(owner.user(), Purpose.DATA_ANALYSIS, false);
        upload(owner, archive, false).andExpect(status().isForbidden());
        http.perform(delete(SOURCES + "/" + id).header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isNoContent());
        Integer count = db.queryForObject("SELECT count(*) FROM publications WHERE source_id = ?", Integer.class, UUID.fromString(id));
        assertThat(count).isZero();
        http.perform(get(summary).header(HttpHeaders.AUTHORIZATION, owner.bearer())).andExpect(status().isNotFound());
    }

    @Test
    void requiresPermissionForPersonalArchiveAndRejectsOversize() throws Exception {
        Session owner = register();
        consents.update(owner.user(), Purpose.DATA_ANALYSIS, true);
        String archive = Files.readString(FIXTURES.resolve("archive.valid.synthetic.json")).replace("synthetic", "personal");
        upload(owner, archive, false).andExpect(status().isForbidden());
        upload(owner, archive, true).andExpect(status().isOk()).andExpect(jsonPath("$.source.datasetKind").value("personal"));
        String oversized = " ".repeat(ArchiveDecoder.MAX_BYTES + 1);
        upload(owner, oversized, true).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void attachesBothOriginsSyncsByStableIdAndRechecksConsentBeforeCommit() throws Exception {
        Session owner = register();
        Session other = register();
        List<String> references = new ArrayList<>();
        Post initial = new Post("post-1", Instant.parse("2026-11-01T08:00:00Z"), "Техническая публикация", "ru",
                List.of("тест"), Instant.parse("2026-11-02T08:00:00Z"), 0L, null, 2L);
        Post refreshed = new Post("post-1", initial.publishedAt(), initial.text(), "ru",
                List.of("обновлено"), Instant.parse("2026-11-03T08:00:00Z"), 3L, null, 2L);
        PlatformConnector blue = connector("bluesky", "public.api.bsky.app", reference -> {
            references.add(reference);
            return new Feed("did:plc:sample", "Тест Bluesky", "sample.test",
                    List.of(reference.startsWith("did:") ? refreshed : initial), true);
        });
        PlatformConnector masto = connector("mastodon", "mastodon.social", reference ->
                new Feed("12345", "Тест Mastodon", "sample", List.of(initial), false));
        SourceService flow = new SourceService(catalog, consents, archives, List.of(blue, masto));

        assertThatThrownBy(() -> flow.connect(owner.user(), "bluesky", "sample.test", false)).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> flow.connect(owner.user(), "bluesky", "sample.test", true)).isInstanceOf(ResponseStatusException.class);
        assertThat(references).isEmpty();
        consents.update(owner.user(), Purpose.EXTERNAL_DATA_IMPORT, true);
        var attach = flow.connect(owner.user(), "bluesky", "sample.test", true);
        var mastodon = flow.connect(owner.user(), "mastodon", "sample", true);
        assertThat(attach.inserted()).isEqualTo(1);
        assertThat(mastodon.source().platform()).isEqualTo("mastodon");
        assertThat(attach.source().partial()).isTrue();
        assertThat(flow.connect(owner.user(), "bluesky", "sample.test", true).source().id()).isEqualTo(attach.source().id());
        var sync = flow.sync(owner.user(), attach.source().id());
        assertThat(sync).satisfies(result -> {
            assertThat(result.updated()).isEqualTo(1);
            assertThat(result.inserted()).isZero();
            assertThat(result.source().postCount()).isEqualTo(1);
        });
        assertThat(references).containsExactly("sample.test", "sample.test", "did:plc:sample");
        assertThatThrownBy(() -> flow.sync(other.user(), attach.source().id())).isInstanceOfSatisfying(
                ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));
        http.perform(get(SOURCES + "/" + attach.source().id() + "/posts").header(HttpHeaders.AUTHORIZATION, owner.bearer()))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].hashtags[0]").value("обновлено"));

        SourceService quota = new SourceService(catalog, consents, archives, List.of(connector("bluesky", "public.api.bsky.app", ref -> {
            throw new ConnectorException(429, "Лимит платформы");
        })));
        assertThatThrownBy(() -> quota.sync(owner.user(), attach.source().id())).isInstanceOfSatisfying(
                ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS));
        assertThat(catalog.owned(owner.user(), attach.source().id()).postCount()).isEqualTo(1);

        SourceService revoke = new SourceService(catalog, consents, archives,
                List.of(connector("bluesky", "public.api.bsky.app", ref -> {
                    consents.update(owner.user(), Purpose.EXTERNAL_DATA_IMPORT, false);
                    return new Feed("did:plc:another", "Другой профиль", "another.test", List.of(initial), false);
                })));
        assertThatThrownBy(() -> revoke.connect(owner.user(), "bluesky", "another.test", true)).isInstanceOfSatisfying(
                ResponseStatusException.class, error -> assertThat(error.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN));
        assertThat(catalog.list(owner.user())).hasSize(2);
    }

    private static PlatformConnector connector(String key, String host, Function<String, Feed> fetch) {
        return new PlatformConnector() {
            @Override public String platform() { return key; }
            @Override public String authority() { return host; }
            @Override public Feed fetch(String profileReference, Runnable checkConsent) {
                checkConsent.run();
                return fetch.apply(profileReference);
            }
        };
    }

    private Session register() throws Exception {
        String email = "sources-test-" + UUID.randomUUID() + "@example.test";
        MvcResult result = http.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("email", email, "password", UUID.randomUUID().toString(),
                                "displayName", "Проверка источников"))))
                .andExpect(status().isCreated()).andReturn();
        JsonNode node = read(result);
        return new Session(UUID.fromString(node.path("user").path("id").asText()), "Bearer " + node.path("accessToken").asText());
    }

    private ResultActions upload(Session owner, String body, boolean confirmed) throws Exception {
        var request = post(SOURCES + "/import").header(HttpHeaders.AUTHORIZATION, owner.bearer())
                .contentType(MediaType.APPLICATION_JSON).content(body);
        if (confirmed) {
            request.header("X-Data-Authorized", "1");
        }
        return http.perform(request);
    }

    private JsonNode read(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsByteArray());
    }
}
