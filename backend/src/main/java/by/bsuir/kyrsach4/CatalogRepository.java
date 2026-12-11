package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
class CatalogRepository {
    private static final String SOURCES = """
            SELECT s.*, (SELECT count(*) FROM publications p WHERE p.source_id = s.id) AS post_count
            FROM data_sources s WHERE s.user_id = :user
            """;

    private final JdbcClient jdbc;

    CatalogRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Source> list(UUID user) {
        return jdbc.sql(SOURCES + " ORDER BY s.created_at DESC, s.id DESC")
                .param("user", user).query(this::row).list();
    }

    Optional<Source> owned(UUID user, UUID source) {
        return jdbc.sql(SOURCES + " AND s.id = :id")
                .param("user", user).param("id", source).query(this::row).optional();
    }

    Optional<Source> byIdentity(UUID user, String key) {
        return jdbc.sql(SOURCES + " AND s.identity_key = :key")
                .param("user", user).param("key", key).query(this::row).optional();
    }

    UUID insert(UUID user, String key, Snapshot snapshot) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO data_sources (id, user_id, identity_key, kind, platform, authority, profile_external_id,
                                          display_name, dataset_kind, handle, last_synced_at, partial, created_at)
                VALUES (:id, :user, :key, :kind, :platform, :authority, :external,
                        :name, :dataset, :handle, :synced, :partial, now())
                """).param("id", id).param("user", user).param("key", key).param("kind", snapshot.kind().name())
                .param("platform", snapshot.origin().platform()).param("authority", snapshot.origin().authority())
                .param("external", snapshot.origin().profileExternalId()).param("name", snapshot.displayName())
                .param("dataset", snapshot.datasetKind()).param("handle", snapshot.handle())
                .param("synced", databaseTime(snapshot.lastSyncedAt())).param("partial", snapshot.partial())
                .update();
        return id;
    }

    void updateExternal(UUID user, UUID id, Snapshot snapshot) {
        jdbc.sql("""
                UPDATE data_sources SET display_name = :name, handle = :handle, last_synced_at = :synced, partial = :partial
                WHERE id = :id AND user_id = :user AND last_synced_at <= :synced
                """).param("name", snapshot.displayName()).param("handle", snapshot.handle())
                .param("synced", databaseTime(snapshot.lastSyncedAt())).param("partial", snapshot.partial())
                .param("id", id).param("user", user).update();
    }

    void delete(UUID user, UUID id) {
        jdbc.sql("DELETE FROM data_sources WHERE user_id = :user AND id = :id")
                .param("user", user).param("id", id).update();
    }

    private Source row(ResultSet rs, int number) throws SQLException {
        return new Source(rs.getObject("id", UUID.class), Kind.valueOf(rs.getString("kind")),
                rs.getString("platform"), rs.getString("authority"), rs.getString("profile_external_id"),
                rs.getString("display_name"), rs.getString("dataset_kind"), readTime(rs, "last_synced_at"),
                rs.getBoolean("partial"), rs.getLong("post_count"), rs.getString("handle"));
    }

    static OffsetDateTime databaseTime(Instant instant) {
        return instant == null ? null : instant.atOffset(ZoneOffset.UTC);
    }

    static Instant readTime(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    static String digest(String value) {
        return digest(value.getBytes(StandardCharsets.UTF_8));
    }

    static String digest(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is unavailable", ex);
        }
    }
}
