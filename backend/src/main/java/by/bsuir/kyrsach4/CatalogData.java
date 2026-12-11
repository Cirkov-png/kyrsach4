package by.bsuir.kyrsach4;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

final class CatalogData {
    private CatalogData() {}

    enum Kind { ARCHIVE, EXTERNAL }

    record Origin(String platform, String authority, String profileExternalId) {}
    record Metrics(Long likes, Long replies, Long reposts) {
        boolean hasValues() {
            return likes != null || replies != null || reposts != null;
        }
    }

    record Publication(String externalId, Instant publishedAt, String text, String language,
                       List<String> hashtags, Instant metricsObservedAt, Metrics metrics) {}

    record Snapshot(Kind kind, Origin origin, String displayName, String datasetKind, String handle,
                    Instant lastSyncedAt, boolean partial, List<Publication> posts) {}

    record Source(UUID id, Kind kind, String platform, String authority, String profileExternalId,
                  String displayName, String datasetKind, Instant lastSyncedAt, boolean partial,
                  long postCount, String handle) {}
    record Changes(Source source, int inserted, int updated, int unchanged) {}
    record Page(List<Publication> items, int page, int size, long total) {}
    record MetricTotal(String total, long available) {}
    record Summary(long postCount, long textPostCount, Instant firstPublishedAt, Instant lastPublishedAt,
                   Double averageTextLength, MetricTotal likes, MetricTotal replies, MetricTotal reposts) {}
    record Filter(String query, OffsetDateTime from, OffsetDateTime to) {}
}
