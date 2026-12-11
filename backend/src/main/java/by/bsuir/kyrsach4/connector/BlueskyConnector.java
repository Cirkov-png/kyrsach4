package by.bsuir.kyrsach4.connector;

import static by.bsuir.kyrsach4.connector.ConnectorFields.counter;
import static by.bsuir.kyrsach4.connector.ConnectorFields.displayName;
import static by.bsuir.kyrsach4.connector.ConnectorFields.language;
import static by.bsuir.kyrsach4.connector.ConnectorFields.publishedAt;
import static by.bsuir.kyrsach4.connector.ConnectorFields.tags;
import static by.bsuir.kyrsach4.connector.ConnectorFields.text;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
final class BlueskyConnector implements PlatformConnector {
    private static final String AUTHORITY = "public.api.bsky.app";
    private static final int MAX_PAGES = 3;
    private static final Pattern DID = Pattern.compile("did:[a-z0-9]+:[A-Za-z0-9._:%-]+");
    private static final Pattern HANDLE = Pattern.compile(
            "(?:[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?\\.)+[a-zA-Z](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?");
    private final ConnectorHttp http;

    BlueskyConnector(ConnectorHttp http) {
        this.http = http;
    }

    @Override
    public String platform() {
        return "bluesky";
    }

    @Override
    public String authority() {
        return AUTHORITY;
    }

    @Override
    public Feed fetch(String profileReference, Runnable checkConsent) {
        String actor = profileReference == null ? "" : profileReference.strip().replaceFirst("^@", "");
        boolean isDid = DID.matcher(actor).matches();
        if (actor.length() > 253 || (!isDid && !HANDLE.matcher(actor).matches())) {
            throw new ConnectorException(400, "Введите имя профиля Bluesky, например example.bsky.social.");
        }

        JsonNode profile = http.get(AUTHORITY, "/xrpc/app.bsky.actor.getProfile", Map.of("actor", actor), checkConsent)
                .body();
        String did = text(profile.path("did"), 253);
        String handle = text(profile.path("handle"), 253);
        if (did == null || !DID.matcher(did).matches() || handle == null || handle.isBlank()
                || (isDid && !actor.equals(did))) {
            throw ConnectorHttp.invalidResponse();
        }

        var parameters = new HashMap<>(Map.of("actor", did, "filter", "posts_no_replies", "limit", "25"));
        var posts = new LinkedHashMap<String, Post>();
        var cursors = new HashSet<String>();
        boolean partial = false;
        for (int page = 0; page < MAX_PAGES; page++) {
            ConnectorHttp.Response response = http.get(AUTHORITY, "/xrpc/app.bsky.feed.getAuthorFeed",
                    Map.copyOf(parameters), checkConsent);
            JsonNode feed = response.body().path("feed");
            if (!feed.isArray()) {
                throw ConnectorHttp.invalidResponse();
            }
            for (JsonNode entry : feed) {
                JsonNode post = entry.path("post");
                String author = text(post.path("author").path("did"), 253);
                if (!post.isObject() || author == null) {
                    partial = true;
                    continue;
                }
                if (!did.equals(author) || entry.hasNonNull("reason") || entry.hasNonNull("reply")
                        || post.path("record").hasNonNull("reply")) {
                    continue;
                }
                Post normalized = normalize(post, did, response.observedAt());
                if (normalized == null) {
                    partial = true;
                } else {
                    posts.putIfAbsent(normalized.externalId(), normalized);
                }
            }
            JsonNode next = response.body().path("cursor");
            if (next.isMissingNode() || next.isNull() || (next.isTextual() && next.textValue().isEmpty())) {
                break;
            }
            String cursor = text(next, 1024);
            if (page == MAX_PAGES - 1 || cursor == null || cursor.isBlank() || !cursors.add(cursor)) {
                partial = true;
                break;
            }
            parameters.put("cursor", cursor);
        }
        return new Feed(did, displayName(profile.path("displayName"), handle), handle,
                List.copyOf(posts.values()), partial);
    }

    private static Post normalize(JsonNode post, String did, Instant observedAt) {
        String externalId = text(post.path("uri"), 1024);
        String prefix = "at://" + did + "/app.bsky.feed.post/";
        JsonNode record = post.path("record");
        String content = text(record.path("text"), 50_000);
        Instant published = publishedAt(record.path("createdAt"), observedAt);
        if (externalId == null || !externalId.startsWith(prefix) || externalId.length() == prefix.length()
                || !externalId.substring(prefix.length()).matches("[A-Za-z0-9._~:-]+")
                || !"app.bsky.feed.post".equals(record.path("$type").textValue())
                || content == null || published == null) {
            return null;
        }
        return new Post(externalId, published, content, language(record.path("langs").path(0)), hashtags(record),
                observedAt, counter(post.path("likeCount")), counter(post.path("replyCount")),
                counter(post.path("repostCount")));
    }

    private static List<String> hashtags(JsonNode record) {
        JsonNode plain = record.path("tags");
        JsonNode facets = record.path("facets");
        if (!plain.isArray() && !facets.isArray()) {
            return null;
        }
        var tagNodes = new ArrayList<JsonNode>();
        if (plain.isArray()) {
            plain.forEach(tagNodes::add);
        }
        if (facets.isArray()) {
            for (JsonNode facet : facets) {
                for (JsonNode feature : facet.path("features")) {
                    if ("app.bsky.richtext.facet#tag".equals(feature.path("$type").textValue())) {
                        tagNodes.add(feature.path("tag"));
                    }
                }
            }
        }
        return tags(tagNodes);
    }
}
