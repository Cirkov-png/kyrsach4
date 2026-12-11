package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.AnalysisData.*;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
class AnalysisRepository {
    private final JdbcTemplate db;
    private final ObjectMapper json;

    AnalysisRepository(JdbcTemplate db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    long countPending(UUID user) {
        return db.queryForObject("SELECT count(*) FROM analysis_jobs WHERE user_id=? AND status IN ('QUEUED','RUNNING')", Long.class, user);
    }

    void createQueued(UUID id, UUID user, CatalogData.Source source, Options options,
                      Instant consentAt, String payload, Instant now) {
        db.update("""
                INSERT INTO analysis_jobs(id,user_id,source_id,source_name,platform,dataset_kind,partial,status,
                period_from,period_to,max_clusters,consent_at,input_json,created_at,next_attempt_at)
                VALUES (?,?,?,?,?,?,?,'QUEUED',?,?,?,?,CAST(? AS jsonb),?,?)
                """, id, user, source.id(), source.displayName(), source.platform(), source.datasetKind(), source.partial(),
                time(options.from() == null ? null : options.from().toInstant()),
                time(options.to() == null ? null : options.to().toInstant()),
                options.maxClusters(), time(consentAt), payload, time(now), time(now));
        db.update("INSERT INTO outbox_events(id,job_id,created_at,next_attempt_at) VALUES (?,?,?,?)",
                UUID.randomUUID(), id, time(now), time(now));
    }

    void startAttempt(UUID id, UUID lease) {
        db.update("""
                UPDATE analysis_jobs SET status='RUNNING',attempts=attempts+1,started_at=COALESCE(started_at,now()),
                lease_id=?,lease_until=now()+interval '90 seconds',error=NULL WHERE id=?
                """, lease, id);
    }

    void saveResult(UUID job, JsonNode result) {
        db.update("INSERT INTO analysis_results(job_id,payload,created_at) VALUES (?,CAST(? AS jsonb),now()) ON CONFLICT(job_id) DO NOTHING",
                job, encode(result));
    }

    void queueRetry(UUID id, Instant ready) {
        db.update("""
                UPDATE analysis_jobs SET status='QUEUED',lease_id=NULL,lease_until=NULL,next_attempt_at=?,
                error='Временная ошибка вычисления. Подготовлена повторная попытка' WHERE id=?
                """, time(ready), id);
        resetEvent(id, ready);
    }

    void finish(UUID id, Status status, String error) {
        db.update("UPDATE analysis_jobs SET status=?,finished_at=now(),lease_id=NULL,lease_until=NULL,error=? WHERE id=?",
                status.name(), error, id);
        db.update("DELETE FROM outbox_events WHERE job_id=?", id);
    }

    int cancelForUser(UUID user) {
        int cancelled = db.update("""
                UPDATE analysis_jobs SET status='CANCELLED',finished_at=now(),lease_id=NULL,lease_until=NULL,
                error='Согласие на анализ отозвано' WHERE user_id=? AND status IN ('QUEUED','RUNNING')
                """, user);
        db.update("DELETE FROM outbox_events WHERE job_id IN (SELECT id FROM analysis_jobs WHERE user_id=? AND status='CANCELLED')", user);
        return cancelled;
    }

    void markPublished(Event event) {
        db.update("""
                UPDATE outbox_events SET published_at=now(),publication_attempts=publication_attempts+1,last_error=NULL
                WHERE id=? AND generation=?
                """, event.id(), event.generation());
    }

    void deferPublication(Event event, long delaySeconds) {
        db.update("""
                UPDATE outbox_events SET publication_attempts=publication_attempts+1,last_error='Broker unavailable',
                next_attempt_at=now()+(? * interval '1 second') WHERE id=? AND generation=?
                """, delaySeconds, event.id(), event.generation());
    }

    Job owned(UUID user, UUID id, boolean result) {
        String selection = result ? "r.payload::text" : "NULL::text";
        return db
                .query(
                        "SELECT j.*, "
                                + selection
                                + " AS result FROM analysis_jobs j "
                                + (result ? "LEFT JOIN analysis_results r ON r.job_id=j.id " : "")
                                + "WHERE j.user_id=? AND j.id=?",
                        this::row,
                        user,
                        id)
                .stream()
                .findFirst()
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.NOT_FOUND, "Анализ не найден"));
    }

    Job lock(UUID user, UUID id) {
        return db
                .query(
                        "SELECT j.*, NULL::text AS result FROM analysis_jobs j WHERE user_id=? AND"
                                + " id=? FOR UPDATE",
                        this::row,
                        user,
                        id)
                .stream()
                .findFirst()
                .orElse(null);
    }

    UUID owner(UUID id) {
        return db
                .query(
                        "SELECT user_id FROM analysis_jobs WHERE id=?",
                        (r, n) -> r.getObject(1, UUID.class),
                        id)
                .stream()
                .findFirst()
                .orElse(null);
    }

    Page list(UUID user, int page, int size) {
        long count =
                db.queryForObject(
                        "SELECT count(*) FROM analysis_jobs WHERE user_id=?", Long.class, user);
        var jobs =
                db.query(
                        """
                        SELECT j.*, NULL::text AS result FROM analysis_jobs j WHERE user_id=?
                        ORDER BY created_at DESC, id DESC LIMIT ? OFFSET ?
                        """,
                        this::row,
                        user,
                        size,
                        (long) page * size);
        return new Page(jobs, page, size, count);
    }

    List<Event> pendingEvents() {
        return db.query(
                """
                SELECT o.id,o.job_id,o.generation,o.publication_attempts FROM outbox_events o
                JOIN analysis_jobs j ON j.id=o.job_id
                WHERE o.published_at IS NULL AND o.next_attempt_at<=now() AND j.status='QUEUED'
                ORDER BY o.next_attempt_at,o.id LIMIT 5
                """,
                (r, n) ->
                        new Event(
                                r.getObject(1, UUID.class),
                                r.getObject(2, UUID.class),
                                r.getLong(3),
                                r.getInt(4)));
    }

    void resetEvent(UUID job, Instant ready) {
        db.update(
                """
                UPDATE outbox_events SET published_at=NULL,generation=generation+1,next_attempt_at=?,last_error=NULL
                WHERE job_id=?
                """,
                time(ready),
                job);
    }

    String input(UUID id) {
        return db.queryForObject(
                "SELECT input_json::text FROM analysis_jobs WHERE id=?", String.class, id);
    }

    Instant consentAt(UUID id) {
        return db.queryForObject(
                        "SELECT consent_at FROM analysis_jobs WHERE id=?", Timestamp.class, id)
                .toInstant();
    }

    UUID lease(UUID id) {
        return db.queryForObject("SELECT lease_id FROM analysis_jobs WHERE id=?", UUID.class, id);
    }

    boolean ready(UUID id) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT next_attempt_at<=now() FROM analysis_jobs WHERE id=?",
                        Boolean.class,
                        id));
    }

    boolean expired(UUID id) {
        return Boolean.TRUE.equals(
                db.queryForObject(
                        "SELECT lease_until<=now() FROM analysis_jobs WHERE id=?",
                        Boolean.class,
                        id));
    }

    List<UUID> expiredJobs() {
        return db.query(
                "SELECT id FROM analysis_jobs WHERE status='RUNNING' AND lease_until<now() LIMIT"
                        + " 30",
                (r, n) -> r.getObject(1, UUID.class));
    }

    JsonNode parse(String value) {
        try {
            return value == null ? null : json.readTree(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Invalid persisted analysis JSON", e);
        }
    }

    String encode(Object value) {
        try {
            return json.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("Cannot encode analysis", e);
        }
    }

    private Job row(ResultSet r, int n) throws SQLException {
        return new Job(
                r.getObject("id", UUID.class),
                r.getObject("source_id", UUID.class),
                r.getString("source_name"),
                r.getString("platform"),
                r.getString("dataset_kind"),
                r.getBoolean("partial"),
                Status.valueOf(r.getString("status")),
                instant(r, "created_at"),
                instant(r, "started_at"),
                instant(r, "finished_at"),
                r.getInt("attempts"),
                instant(r, "period_from"),
                instant(r, "period_to"),
                r.getInt("max_clusters"),
                r.getString("error"),
                parse(r.getString("result")));
    }

    static Timestamp time(Instant value) {
        return value == null ? null : Timestamp.from(value);
    }

    private static Instant instant(ResultSet r, String name) throws SQLException {
        Timestamp t = r.getTimestamp(name);
        return t == null ? null : t.toInstant();
    }
}
