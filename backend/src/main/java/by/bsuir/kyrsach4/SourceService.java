package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import by.bsuir.kyrsach4.ConsentPreference.Purpose;
import by.bsuir.kyrsach4.connector.ConnectorException;
import by.bsuir.kyrsach4.connector.PlatformConnector;
import by.bsuir.kyrsach4.connector.PlatformConnector.Feed;
import by.bsuir.kyrsach4.connector.PlatformConnector.Post;
import java.io.InputStream;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

@Service
class SourceService {
    private static final Logger log = LoggerFactory.getLogger(SourceService.class);
    private static final Purpose EXTERNAL = Purpose.EXTERNAL_DATA_IMPORT;
    private final CatalogStore catalog;
    private final ConsentService consents;
    private final ArchiveDecoder archives;
    private final Map<String, PlatformConnector> connectors;

    SourceService(CatalogStore catalog, ConsentService consents, ArchiveDecoder archives,
                  List<PlatformConnector> connectors) {
        this.catalog = catalog;
        this.consents = consents;
        this.archives = archives;
        this.connectors = connectors.stream()
                .collect(Collectors.toUnmodifiableMap(PlatformConnector::platform, Function.identity()));
    }

    Changes importArchive(UUID user, InputStream input, boolean authorized) {
        consents.requireGranted(user, Purpose.DATA_ANALYSIS);
        Snapshot archive = archives.decode(input, authorized);
        Changes changes = catalog.save(user, archive, null, Purpose.DATA_ANALYSIS, AuditEvent.Action.ARCHIVE_IMPORTED);
        trace("archive_imported", changes);
        return changes;
    }

    Changes connect(UUID user, String platform, String handle, boolean confirmed) {
        if (!confirmed) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Подтвердите право на обработку данных профиля");
        }
        consents.requireGranted(user, EXTERNAL);
        PlatformConnector connector = connector(platform);
        Snapshot snapshot = fetch(user, connector, handle.strip());
        Changes changes = catalog.save(user, snapshot, null, EXTERNAL, AuditEvent.Action.SOURCE_CONNECTED);
        trace("source_connected", changes);
        return changes;
    }

    Changes sync(UUID user, UUID id) {
        Source source = catalog.owned(user, id);
        if (source.kind() != Kind.EXTERNAL) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Архив обновляется повторной загрузкой");
        }
        consents.requireGranted(user, EXTERNAL);
        PlatformConnector connector = connector(source.platform());
        Snapshot snapshot = fetch(user, connector, source.profileExternalId());
        Changes changes = catalog.save(user, snapshot, id, EXTERNAL, AuditEvent.Action.SOURCE_SYNCED);
        trace("source_synced", changes);
        return changes;
    }

    private PlatformConnector connector(String platform) {
        PlatformConnector connector = connectors.get(platform);
        if (connector == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Выберите Bluesky или Mastodon");
        }
        return connector;
    }

    private Snapshot fetch(UUID user, PlatformConnector connector, String reference) {
        Feed feed;
        try {
            feed = connector.fetch(reference, () -> consents.requireGranted(user, EXTERNAL));
        } catch (ConnectorException ex) {
            log.warn("event=source_fetch_failed provider={} status={}", connector.authority(), ex.status());
            throw new ResponseStatusException(HttpStatusCode.valueOf(ex.status()), ex.getMessage());
        }
        String profileId = feed.profileExternalId();
        String handle = feed.handle();
        if (!validExternalId(profileId) || handle == null || handle.isBlank() || handle.length() > 253
                || handle.codePoints().anyMatch(Character::isISOControl)) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, "Платформа вернула некорректный профиль");
        }
        String display = feed.displayName() == null ? "" : feed.displayName().replace("\u0000", "").strip();
        Map<String, Publication> normalized = new LinkedHashMap<>();
        boolean partial = feed.partial();
        for (Post post : feed.posts()) {
            Publication record = normalize(post);
            if (record == null) {
                partial = true;
            } else {
                normalized.putIfAbsent(record.externalId(), record);
            }
        }
        Origin origin = new Origin(connector.platform(), connector.authority(), profileId);
        return new Snapshot(Kind.EXTERNAL, origin, ArchiveDecoder.shorten(display.isBlank() ? handle : display, 120),
                "personal", handle, truncated(Instant.now()), partial, List.copyOf(normalized.values()));
    }

    private static Publication normalize(Post post) {
        if (!validExternalId(post.externalId()) || post.publishedAt() == null) {
            return null;
        }
        Metrics metrics = new Metrics(validCounter(post.likes()), validCounter(post.replies()), validCounter(post.reposts()));
        Instant observed = post.metricsObservedAt();
        if (observed != null && observed.isBefore(post.publishedAt()) || observed == null && metrics.hasValues()) {
            metrics = new Metrics(null, null, null);
            observed = null;
        }
        String text = post.text() == null ? "" : ArchiveDecoder.shorten(post.text().replace("\u0000", ""), 50_000);
        String language = post.language();
        if (language != null && (language.length() < 2 || language.length() > 35
                || language.codePoints().anyMatch(Character::isISOControl))) {
            language = null;
        }
        List<String> tags = post.hashtags() == null ? null : post.hashtags().stream()
                .filter(tag -> tag != null && !tag.isEmpty() && tag.codePointCount(0, tag.length()) <= 100
                        && tag.codePoints().noneMatch(cp -> cp == '#' || Character.isWhitespace(cp)
                        || Character.isSpaceChar(cp) || Character.isISOControl(cp)))
                .distinct().sorted().limit(100).toList();
        return new Publication(post.externalId(), truncated(post.publishedAt()), text, language, tags, truncated(observed), metrics);
    }

    private static Long validCounter(Long count) {
        return count != null && count >= 0 && count <= ArchiveDecoder.MAX_COUNTER ? count : null;
    }

    private static void trace(String event, Changes changes) {
        log.info("event={} source={} inserted={} updated={} unchanged={}", event,
                changes.source().id(), changes.inserted(), changes.updated(), changes.unchanged());
    }

    private static boolean validExternalId(String id) {
        return id != null && !id.isEmpty() && id.length() <= 1024
                && id.codePoints().noneMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp)
                || Character.isISOControl(cp));
    }

    private static Instant truncated(Instant value) {
        return value == null ? null : value.truncatedTo(ChronoUnit.MICROS);
    }
}
