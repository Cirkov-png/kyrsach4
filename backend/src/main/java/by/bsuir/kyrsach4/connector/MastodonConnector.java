package by.bsuir.kyrsach4.connector;

import static by.bsuir.kyrsach4.connector.ConnectorFields.counter;
import static by.bsuir.kyrsach4.connector.ConnectorFields.displayName;
import static by.bsuir.kyrsach4.connector.ConnectorFields.language;
import static by.bsuir.kyrsach4.connector.ConnectorFields.publishedAt;
import static by.bsuir.kyrsach4.connector.ConnectorFields.tags;
import static by.bsuir.kyrsach4.connector.ConnectorFields.text;

import com.fasterxml.jackson.databind.JsonNode;
import java.net.URI;
import java.net.http.HttpHeaders;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import org.springframework.stereotype.Component;

@Component
final class MastodonConnector implements PlatformConnector {
    private static final String AUTHORITY = "mastodon.social";
    private static final String ACCOUNTS = "/api/v1/accounts/";
    private static final int MAX_PAGES = 3;
    private static final Pattern ID = Pattern.compile("[0-9]{1,40}");
    private static final Pattern LOCAL_ACCOUNT = Pattern.compile(
            "([a-z0-9_]{1,64})(?:@mastodon\\.social)?", Pattern.CASE_INSENSITIVE);
    private static final Pattern NEXT_LINK = Pattern.compile(
            "<([^>]+)>\\s*;\\s*rel\\s*=\\s*(?:\"next\"|next(?=[\\s,;]|$))", Pattern.CASE_INSENSITIVE);
    private final ConnectorHttp http;

    MastodonConnector(ConnectorHttp http) {
        this.http = http;
    }

    @Override
    public String platform() {
        return "mastodon";
    }

    @Override
    public String authority() {
        return AUTHORITY;
    }

    @Override
    public Feed fetch(String profileReference, Runnable checkConsent) {
        String reference = profileReference == null ? "" : profileReference.strip();
        boolean usesId = ID.matcher(reference).matches();
        JsonNode profile = usesId
                ? http.get(AUTHORITY, ACCOUNTS + reference, Map.of(), checkConsent).body()
                : http.get(AUTHORITY, ACCOUNTS + "lookup", Map.of("acct", localHandle(reference)), checkConsent)
                        .body();
        String profileId = text(profile.path("id"), 40);
        String account = text(profile.path("acct"), 120);
        if (profileId == null || !ID.matcher(profileId).matches() || account == null
                || !LOCAL_ACCOUNT.matcher(account).matches() || (usesId && !reference.equals(profileId))) {
            throw ConnectorHttp.invalidResponse();
        }

        String path = ACCOUNTS + profileId + "/statuses";
        var parameters = new HashMap<>(Map.of("exclude_replies", "true", "exclude_reblogs", "true", "limit", "20"));
        var posts = new LinkedHashMap<String, Post>();
        var cursors = new HashSet<String>();
        boolean partial = false;
        for (int page = 0; page < MAX_PAGES; page++) {
            ConnectorHttp.Response response = http.get(AUTHORITY, path, Map.copyOf(parameters), checkConsent);
            if (!response.body().isArray()) {
                throw ConnectorHttp.invalidResponse();
            }
            for (JsonNode status : response.body()) {
                JsonNode author = status.path("account").path("id");
                JsonNode visibility = status.path("visibility");
                if (!status.isObject() || !author.isTextual() || !visibility.isTextual()) {
                    partial = true;
                    continue;
                }
                if (!profileId.equals(author.textValue()) || !"public".equals(visibility.textValue())
                        || status.hasNonNull("reblog") || status.hasNonNull("in_reply_to_id")) {
                    continue;
                }
                Post normalized = normalize(status, response.observedAt());
                if (normalized == null) {
                    partial = true;
                } else {
                    posts.putIfAbsent(normalized.externalId(), normalized);
                }
            }
            String next = nextCursor(response.headers(), path);
            if (next == null) {
                break;
            }
            if (page == MAX_PAGES - 1 || next.isEmpty() || !cursors.add(next)) {
                partial = true;
                break;
            }
            parameters.put("max_id", next);
        }
        String handle = "@" + localHandle(account) + "@" + AUTHORITY;
        return new Feed(profileId, displayName(profile.path("display_name"), handle), handle,
                List.copyOf(posts.values()), partial);
    }

    private static String localHandle(String reference) {
        var handle = LOCAL_ACCOUNT.matcher(reference.replaceFirst("^@", ""));
        if (!handle.matches()) {
            throw new ConnectorException(400, "Введите имя профиля @имя@mastodon.social.");
        }
        return handle.group(1).toLowerCase(Locale.ROOT);
    }

    private static Post normalize(JsonNode status, Instant observedAt) {
        String externalId = text(status.path("id"), 40);
        String content = text(status.path("content"), 50_000);
        Instant published = publishedAt(status.path("created_at"), observedAt);
        if (externalId == null || !ID.matcher(externalId).matches() || content == null || published == null) {
            return null;
        }
        JsonNode collection = status.path("tags");
        List<String> hashtags = null;
        if (collection.isArray()) {
            var tagNodes = new ArrayList<JsonNode>();
            collection.forEach(tag -> tagNodes.add(tag.path("name")));
            hashtags = tags(tagNodes);
        }
        return new Post(externalId, published, MastodonText.plain(content), language(status.path("language")),
                hashtags, observedAt, counter(status.path("favourites_count")), counter(status.path("replies_count")),
                counter(status.path("reblogs_count")));
    }

    // Absent means the feed ended, empty means the next link was unusable.
    private static String nextCursor(HttpHeaders headers, String path) {
        for (String value : headers.allValues("Link")) {
            var matcher = NEXT_LINK.matcher(value);
            if (matcher.find()) {
                return cursorFromLink(matcher.group(1), path);
            }
        }
        return null;
    }

    private static String cursorFromLink(String link, String path) {
        try {
            URI uri = URI.create(link);
            if (!"https".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getHost()) || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443) || !path.equals(uri.getRawPath())
                    || uri.getRawQuery() == null) {
                return "";
            }
            for (String parameter : uri.getRawQuery().split("&")) {
                if (parameter.startsWith("max_id=")) {
                    String cursor = parameter.substring("max_id=".length());
                    return ID.matcher(cursor).matches() ? cursor : "";
                }
            }
        } catch (IllegalArgumentException ignored) {
            // An invalid link never becomes a request.
        }
        return "";
    }
}
