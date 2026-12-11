package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.stereotype.Repository;

import static by.bsuir.kyrsach4.CatalogRepository.databaseTime;
import static by.bsuir.kyrsach4.CatalogRepository.digest;
import static by.bsuir.kyrsach4.CatalogRepository.readTime;

@Repository
class PublicationRepository {
    private static final int BATCH_SIZE = 250;
    private static final String NONEMPTY = "p.content ~ '[^[:space:]]'";
    private static final String SAVE_POST = """
            INSERT INTO publications (id, source_id, external_key, external_id, published_at, content, language,
                                      hashtags_known, metrics_observed_at, likes, replies, reposts, fingerprint)
            VALUES (:id, :source, :key, :external, :date, :content, :language,
                    :known, :observed, :likes, :replies, :reposts, :fingerprint)
            ON CONFLICT (source_id, external_key) DO UPDATE SET
                published_at = EXCLUDED.published_at, content = EXCLUDED.content, language = EXCLUDED.language,
                hashtags_known = EXCLUDED.hashtags_known, metrics_observed_at = EXCLUDED.metrics_observed_at,
                likes = EXCLUDED.likes, replies = EXCLUDED.replies, reposts = EXCLUDED.reposts,
                fingerprint = EXCLUDED.fingerprint
            """;

    enum Sort {
        newest("p.published_at DESC, p.id DESC"),
        oldest("p.published_at ASC, p.id ASC"),
        likes("p.likes DESC NULLS LAST, p.published_at DESC, p.id DESC"),
        replies("p.replies DESC NULLS LAST, p.published_at DESC, p.id DESC"),
        reposts("p.reposts DESC NULLS LAST, p.published_at DESC, p.id DESC");

        final String sql;
        Sort(String sql) { this.sql = sql; }
    }

    record Counts(int inserted, int updated, int unchanged) {
        Counts add(Counts other) {
            return new Counts(inserted + other.inserted, updated + other.updated, unchanged + other.unchanged);
        }
    }
    private record Existing(UUID id, String externalKey, String fingerprint, Instant observed) {}
    private record Query(String where, MapSqlParameterSource args) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final ObjectWriter json;

    PublicationRepository(NamedParameterJdbcTemplate jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.json = mapper.writerFor(Publication.class);
    }

    Counts save(UUID source, List<Publication> posts) {
        Counts total = new Counts(0, 0, 0);
        for (int first = 0; first < posts.size(); first += BATCH_SIZE) {
            total = total.add(saveBatch(source, posts.subList(first, Math.min(first + BATCH_SIZE, posts.size()))));
        }
        return total;
    }

    private Counts saveBatch(UUID source, List<Publication> batch) {
        Map<String, Existing> previous = existing(source, batch);
        List<SqlParameterSource> writes = new ArrayList<>();
        List<SqlParameterSource> clearTags = new ArrayList<>();
        List<SqlParameterSource> newTags = new ArrayList<>();
        int inserted = 0;
        int updated = 0;

        for (Publication post : batch) {
            String key = digest(post.externalId());
            Existing old = previous.get(key);
            String fingerprint = fingerprint(post);
            if (old != null && (old.fingerprint().equals(fingerprint) || olderThanStored(post, old))) {
                continue;
            }

            UUID id = old == null ? UUID.randomUUID() : old.id();
            writes.add(postParameters(id, source, post, key, fingerprint));
            if (old == null) {
                inserted++;
            } else {
                updated++;
                clearTags.add(new MapSqlParameterSource("id", id));
            }
            if (post.hashtags() != null) {
                for (String tag : post.hashtags()) {
                    newTags.add(new MapSqlParameterSource("id", id).addValue("tag", tag));
                }
            }
        }

        writeBatch(SAVE_POST, writes);
        writeBatch("DELETE FROM publication_hashtags WHERE publication_id = :id", clearTags);
        writeBatch("INSERT INTO publication_hashtags (publication_id, tag) VALUES (:id, :tag)", newTags);
        return new Counts(inserted, updated, batch.size() - inserted - updated);
    }

    private Map<String, Existing> existing(UUID source, List<Publication> batch) {
        var params = new MapSqlParameterSource("source", source)
                .addValue("keys", batch.stream().map(post -> digest(post.externalId())).toList());
        List<Existing> found = jdbc.query("""
                SELECT id, external_key, fingerprint, metrics_observed_at FROM publications
                WHERE source_id = :source AND external_key IN (:keys)
                """, params, (row, number) -> new Existing(row.getObject("id", UUID.class),
                row.getString("external_key"), row.getString("fingerprint"), readTime(row, "metrics_observed_at")));
        Map<String, Existing> result = new HashMap<>();
        found.forEach(value -> result.put(value.externalKey(), value));
        return result;
    }

    private static boolean olderThanStored(Publication post, Existing old) {
        return old.observed() != null
                && (post.metricsObservedAt() == null || post.metricsObservedAt().isBefore(old.observed()));
    }

    private void writeBatch(String sql, List<SqlParameterSource> parameters) {
        if (!parameters.isEmpty()) {
            jdbc.batchUpdate(sql, parameters.toArray(SqlParameterSource[]::new));
        }
    }

    private String fingerprint(Publication post) {
        try {
            return digest(json.writeValueAsBytes(post));
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException("Cannot serialize normalized publication", ex);
        }
    }

    private static MapSqlParameterSource postParameters(UUID id, UUID source, Publication post,
                                                        String key, String fingerprint) {
        return new MapSqlParameterSource("id", id).addValue("source", source).addValue("key", key)
                .addValue("external", post.externalId()).addValue("date", databaseTime(post.publishedAt()))
                .addValue("content", post.text()).addValue("language", post.language())
                .addValue("known", post.hashtags() != null).addValue("observed", databaseTime(post.metricsObservedAt()))
                .addValue("likes", post.metrics().likes()).addValue("replies", post.metrics().replies())
                .addValue("reposts", post.metrics().reposts()).addValue("fingerprint", fingerprint);
    }

    Page list(UUID source, Filter filter, Sort sort, int page, int size) {
        Query query = filter(source, filter);
        long total = jdbc.queryForObject("SELECT count(*)" + query.where(), query.args(), Long.class);
        query.args().addValue("limit", size).addValue("offset", (long) page * size);
        List<Publication> result = jdbc.query("""
                SELECT p.*, ARRAY(SELECT h.tag FROM publication_hashtags h
                                  WHERE h.publication_id = p.id ORDER BY h.tag) AS tags
                """ + query.where() + " ORDER BY " + sort.sql + " LIMIT :limit OFFSET :offset",
                query.args(), this::row);
        return new Page(result, page, size, total);
    }

    Summary summary(UUID source, Filter filter) {
        Query query = filter(source, filter);
        String sql = """
                SELECT count(*) AS post_count,
                       count(*) FILTER (WHERE %1$s) AS text_count,
                       min(p.published_at) AS first_at, max(p.published_at) AS last_at,
                       avg(char_length(p.content)) FILTER (WHERE %1$s) AS avg_length,
                       COALESCE(sum(p.likes), 0)::text AS likes_total, count(p.likes) AS likes_count,
                       COALESCE(sum(p.replies), 0)::text AS replies_total, count(p.replies) AS replies_count,
                       COALESCE(sum(p.reposts), 0)::text AS reposts_total, count(p.reposts) AS reposts_count
                """.formatted(NONEMPTY);
        return jdbc.queryForObject(sql + query.where(), query.args(), (rs, number) -> new Summary(
                rs.getLong("post_count"), rs.getLong("text_count"), readTime(rs, "first_at"), readTime(rs, "last_at"),
                nullableDouble(rs, "avg_length"), total(rs, "likes"), total(rs, "replies"), total(rs, "reposts")));
    }


    private static Double nullableDouble(ResultSet rs, String column) throws SQLException {
        var number = rs.getBigDecimal(column);
        return number == null ? null : number.doubleValue();
    }
    private static MetricTotal total(ResultSet rs, String metric) throws SQLException {
        return new MetricTotal(rs.getString(metric + "_total"), rs.getLong(metric + "_count"));
    }

    private static Query filter(UUID source, Filter filter) {
        StringBuilder where = new StringBuilder(" FROM publications p WHERE p.source_id = :source");
        var args = new MapSqlParameterSource("source", source);
        if (filter.query() != null) {
            where.append(" AND strpos(lower(p.content), lower(:query)) > 0");
            args.addValue("query", filter.query());
        }
        if (filter.from() != null) {
            where.append(" AND p.published_at >= :from");
            args.addValue("from", filter.from());
        }
        if (filter.to() != null) {
            where.append(" AND p.published_at < :to");
            args.addValue("to", filter.to());
        }
        return new Query(where.toString(), args);
    }

    private Publication row(ResultSet rs, int number) throws SQLException {
        List<String> tags = null;
        if (rs.getBoolean("hashtags_known")) {
            java.sql.Array sqlTags = rs.getArray("tags");
            try {
                tags = List.copyOf(Arrays.asList((String[]) sqlTags.getArray()));
            } finally {
                sqlTags.free();
            }
        }
        return new Publication(rs.getString("external_id"), readTime(rs, "published_at"), rs.getString("content"),
                rs.getString("language"), tags, readTime(rs, "metrics_observed_at"),
                new Metrics(rs.getObject("likes", Long.class), rs.getObject("replies", Long.class),
                        rs.getObject("reposts", Long.class)));
    }
}
