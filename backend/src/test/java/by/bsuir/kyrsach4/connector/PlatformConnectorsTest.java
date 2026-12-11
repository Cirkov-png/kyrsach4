package by.bsuir.kyrsach4.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.http.HttpHeaders;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class PlatformConnectorsTest {
    private static final Instant OBSERVED_AT = Instant.parse("2026-11-03T10:00:00Z");
    private final ObjectMapper objectMapper = new ObjectMapper();
    private final ConnectorHttp http = mock(ConnectorHttp.class);

    @Test
    void blueskyJoinsPagesAndKeepsOnlyOriginalPostsWithValidFields() throws Exception {
        when(http.get(eq("public.api.bsky.app"), eq("/xrpc/app.bsky.actor.getProfile"), eq(Map.of("actor", "demo.example")), any()))
                .thenReturn(response("""
                        {"did":"did:example:demo","handle":"demo.example","displayName":" "}
                        """));
        String post = """
                {"post":{"uri":"at://did:example:demo/app.bsky.feed.post/demo-1","author":{"did":"did:example:demo"},
                 "record":{"$type":"app.bsky.feed.post","createdAt":"2026-11-01T09:15:00Z","text":"",
                 "langs":["ru"],"tags":["проект","проект"]},"likeCount":0,"repostCount":1}}
                """;
        String excluded = """
                {"reason":{"$type":"app.bsky.feed.defs#reasonRepost"},"post":{"author":{"did":"did:example:other"}}}
                """;
        String invalidOwnPost = """
                {"post":{"author":{"did":"did:example:demo"},"record":{"text":"Нет даты"}}}
                """;
        Map<String, String> pageOne = Map.of("actor", "did:example:demo", "filter", "posts_no_replies", "limit", "25");
        Map<String, String> pageTwo = Map.of("actor", "did:example:demo", "filter", "posts_no_replies", "limit", "25",
                "cursor", "2026-11-03T09:57:04Z");
        when(http.get(eq("public.api.bsky.app"), eq("/xrpc/app.bsky.feed.getAuthorFeed"), eq(pageOne), any()))
                .thenReturn(response(("""
                        {"feed":[%s,%s,%s],"cursor":"2026-11-03T09:57:04Z"}
                        """).formatted(post, excluded, invalidOwnPost)));
        when(http.get(eq("public.api.bsky.app"), eq("/xrpc/app.bsky.feed.getAuthorFeed"), eq(pageTwo), any()))
                .thenReturn(response("{\"feed\":[" + post + "]}"));

        PlatformConnector.Feed feed = new BlueskyConnector(http).fetch("@demo.example", () -> {});

        assertThat(feed.profileExternalId()).isEqualTo("did:example:demo");
        assertThat(feed.displayName()).isEqualTo("demo.example");
        assertThat(feed.partial()).isTrue();
        assertThat(feed.posts()).containsExactly(new PlatformConnector.Post(
                "at://did:example:demo/app.bsky.feed.post/demo-1", Instant.parse("2026-11-01T09:15:00Z"),
                "", "ru", List.of("проект"), OBSERVED_AT, 0L, null, 1L));
        verify(http).get(eq("public.api.bsky.app"), eq("/xrpc/app.bsky.feed.getAuthorFeed"), eq(pageTwo), any());
    }

    @Test
    void mastodonExtractsVisibleTextAndDoesNotFollowForeignLinks() throws Exception {
        when(http.get(eq("mastodon.social"), eq("/api/v1/accounts/lookup"), eq(Map.of("acct", "demo")), any()))
                .thenReturn(response("{\"id\":\"9001\",\"acct\":\"Demo\",\"display_name\":\"Demo profile\"}"));
        String status = """
                [{"id":"10001","account":{"id":"9001"},"created_at":"2026-11-02T07:30:00Z",
                  "content":"<p>Тест &amp; тег <span class='invisible'>https://</span><span>#проект</span></p><p>Абзац</p>",
                  "visibility":"public","language":"ru","in_reply_to_id":null,"reblog":null,
                  "tags":[{"name":"проект"}],"favourites_count":2,"replies_count":1,"reblogs_count":0},
                 {"id":"10002","account":{"id":"9001"},"visibility":"unlisted"},
                 {"id":"10003","account":{"id":"9001"},"visibility":"public","in_reply_to_id":"10001"}]
                """;
        Map<String, String> pageOne = Map.of("limit", "20", "exclude_replies", "true", "exclude_reblogs", "true");
        Map<String, String> pageTwo = Map.of("limit", "20", "exclude_replies", "true", "exclude_reblogs", "true",
                "max_id", "10001");
        String path = "/api/v1/accounts/9001/statuses";
        when(http.get(eq("mastodon.social"), eq(path), eq(pageOne), any()))
                .thenReturn(response(status, Map.of("Link", List.of(
                        "<https://mastodon.social" + path + "?limit=20&exclude_replies=true&max_id=10001>; rel=\"next\""))));
        when(http.get(eq("mastodon.social"), eq(path), eq(pageTwo), any()))
                .thenReturn(response("[]", Map.of("Link", List.of(
                        "<https://example.invalid" + path + "?max_id=9999>; rel=\"next\""))));
        PlatformConnector.Feed feed = new MastodonConnector(http).fetch("@Demo@mastodon.social", () -> {});

        assertThat(feed.handle()).isEqualTo("@demo@mastodon.social");
        assertThat(feed.profileExternalId()).isEqualTo("9001");
        assertThat(feed.partial()).isTrue();
        assertThat(feed.posts()).containsExactly(new PlatformConnector.Post(
                "10001", Instant.parse("2026-11-02T07:30:00Z"), "Тест & тег #проект Абзац",
                "ru", List.of("проект"), OBSERVED_AT, 2L, 1L, 0L));
        verify(http).get(eq("mastodon.social"), eq(path), eq(pageTwo), any());
    }

    @Test
    void mastodonCanSyncByStableIdAndRejectsRemoteHandlesBeforeNetwork() throws Exception {
        assertThatThrownBy(() -> new MastodonConnector(http).fetch("@visitor@remote.example", () -> {}))
                .isInstanceOfSatisfying(ConnectorException.class, error -> assertThat(error.status()).isEqualTo(400));
        verifyNoInteractions(http);
        when(http.get(eq("mastodon.social"), eq("/api/v1/accounts/9001"), eq(Map.of()), any()))
                .thenReturn(response("{\"id\":\"9001\",\"acct\":\"demo\"}"));
        when(http.get(eq("mastodon.social"), eq("/api/v1/accounts/9001/statuses"), any(), any()))
                .thenReturn(response("[]"));

        assertThat(new MastodonConnector(http).fetch("9001", () -> {}).partial()).isFalse();
    }

    private ConnectorHttp.Response response(String body) throws Exception {
        return response(body, Map.of());
    }

    private ConnectorHttp.Response response(String body, Map<String, List<String>> headers) throws Exception {
        return new ConnectorHttp.Response(objectMapper.readTree(body), HttpHeaders.of(headers, (name, value) -> true),
                OBSERVED_AT);
    }
}
