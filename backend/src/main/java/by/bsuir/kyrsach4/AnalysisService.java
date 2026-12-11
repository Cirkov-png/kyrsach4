package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.AnalysisData.*;
import by.bsuir.kyrsach4.AnalysisData.Page;
import by.bsuir.kyrsach4.CatalogData.*;
import by.bsuir.kyrsach4.ConsentPreference.Purpose;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

@Service
class AnalysisService {
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);
    private final AnalysisRepository jobs;
    private final CatalogStore catalog;
    private final UserRepository users;
    private final ConsentRepository consents;
    private final AuditRepository audit;
    private final ObjectMapper json;

    AnalysisService(
            AnalysisRepository jobs,
            CatalogStore catalog,
            UserRepository users,
            ConsentRepository consents,
            AuditRepository audit,
            ObjectMapper json) {
        this.jobs = jobs;
        this.catalog = catalog;
        this.users = users;
        this.consents = consents;
        this.audit = audit;
        this.json = json;
    }

    @Transactional
    public Job create(UUID user, Options options) {
        lockUser(user);
        Source source = catalog.owned(user, options.sourceId());
        ConsentPreference consent = currentConsent(user);
        long pending = jobs.countPending(user);
        if (pending >= 5)
            throw new ResponseStatusException(
                    HttpStatus.TOO_MANY_REQUESTS, "Дождитесь завершения текущих анализов");
        var page =
                catalog.posts(
                        user,
                        source.id(),
                        new Filter(null, options.from(), options.to()),
                        PublicationRepository.Sort.oldest,
                        0,
                        1001);
        if (page.total() == 0) throw bad("В выбранном периоде нет публикаций");
        if (page.total() > 1000)
            throw bad("За один анализ обрабатывается до 1000 публикаций. Сократите период");
        long characters =
                page.items().stream()
                        .mapToLong(p -> p.text().codePointCount(0, p.text().length()))
                        .sum();
        if (characters > 2_000_000) throw bad("Тексты превышают предел анализа. Сократите период");
        UUID id = UUID.randomUUID();
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        ObjectNode input = json.createObjectNode();
        input.put("schemaVersion", 1).put("jobId", id.toString());
        input.putObject("source")
                .put("name", source.displayName())
                .put("platform", source.platform())
                .put("datasetKind", source.datasetKind())
                .put("partial", source.partial());
        ObjectNode period = input.putObject("period");
        period.put("from", options.from() == null ? null : options.from().toInstant().toString());
        period.put("to", options.to() == null ? null : options.to().toInstant().toString());
        input.putObject("parameters").put("maxClusters", options.maxClusters()).put("seed", 42);
        var posts = input.putArray("posts");
        for (Publication p : page.items()) {
            var post = posts.addObject();
            post.put("id", p.externalId())
                    .put("publishedAt", p.publishedAt().toString())
                    .put("text", p.text())
                    .set("hashtags", json.valueToTree(p.hashtags()));
            post.put("likes", p.metrics().likes())
                    .put("replies", p.metrics().replies())
                    .put("reposts", p.metrics().reposts());
        }
        String payload = jobs.encode(input);
        if (payload.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 5 * 1024 * 1024)
            throw bad("Размер подготовленных данных превышает 5 МиБ. Сократите период");
        jobs.createQueued(id, user, source, options, consent.updatedAt, payload, now);
        audit.save(
                new AuditEvent(
                        user, AuditEvent.Action.ANALYSIS_CREATED, Purpose.DATA_ANALYSIS, now));
        log.info("event=analysis_queued job={} source={} posts={}", id, source.id(), page.total());
        return jobs.owned(user, id, false);
    }

    @Transactional(readOnly = true)
    public Page list(UUID user, int page, int size) {
        if (page < 0 || page > 1_000_000 || size < 1 || size > 100)
            throw bad("Некорректная страница");
        return jobs.list(user, page, size);
    }

    @Transactional(readOnly = true)
    public Job get(UUID user, UUID id) {
        return jobs.owned(user, id, true);
    }

    @Transactional
    public Job cancel(UUID user, UUID id) {
        lockUser(user);
        Job job = jobs.lock(user, id);
        if (job == null)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Анализ не найден");
        if (job.status() == Status.CANCELLED) return job;
        if (job.status() == Status.COMPLETED || job.status() == Status.FAILED)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Анализ уже завершён");
        terminal(id, Status.CANCELLED, null);
        audit.save(
                new AuditEvent(
                        user,
                        AuditEvent.Action.ANALYSIS_CANCELLED,
                        Purpose.DATA_ANALYSIS,
                        Instant.now()));
        return jobs.owned(user, id, false);
    }

    @Transactional
    public Claim claim(UUID id) {
        UUID user = jobs.owner(id);
        if (user == null || users.lockById(user).isEmpty()) return null;
        Job job = jobs.lock(user, id);
        if (job == null || job.status() != Status.QUEUED || !jobs.ready(id)) return null;
        if (!consentValid(user, id)) {
            terminal(id, Status.CANCELLED, "Согласие изменено или отозвано");
            return null;
        }
        UUID lease = UUID.randomUUID();
        jobs.startAttempt(id, lease);
        log.info("event=analysis_claimed job={} source={} attempt={}", id, job.sourceId(), job.attempts() + 1);
        String input = jobs.input(id);
        return new Claim(id, user, lease, input, jobs.parse(input).path("posts").size(), job.partial());
    }

    @Transactional
    public void complete(Claim claim, JsonNode result) {
        if (users.lockById(claim.user()).isEmpty()) return;
        Job job = jobs.lock(claim.user(), claim.id());
        if (!currentAttempt(job, claim)) return;
        if (!consentValid(claim.user(), claim.id())) {
            terminal(claim.id(), Status.CANCELLED, "Согласие изменено или отозвано");
            return;
        }
        jobs.saveResult(claim.id(), result);
        terminal(claim.id(), Status.COMPLETED, null);
        audit.save(
                new AuditEvent(
                        claim.user(),
                        AuditEvent.Action.ANALYSIS_COMPLETED,
                        Purpose.DATA_ANALYSIS,
                        Instant.now()));
    }

    @Transactional
    public void failed(Claim claim, boolean retryable) {
        if (users.lockById(claim.user()).isEmpty()) return;
        Job job = jobs.lock(claim.user(), claim.id());
        if (!currentAttempt(job, claim)) return;
        retryOrFinish(job, retryable);
    }

    @Transactional
    public void recover(UUID id) {
        UUID user = jobs.owner(id);
        if (user == null || users.lockById(user).isEmpty()) return;
        Job job = jobs.lock(user, id);
        if (job != null && job.status() == Status.RUNNING && jobs.expired(id))
            retryOrFinish(job, true);
    }

    private void retryOrFinish(Job job, boolean retryable) {
        if (!consentValid(jobs.owner(job.id()), job.id())) {
            terminal(job.id(), Status.CANCELLED, "Согласие изменено или отозвано");
            return;
        }
        if (!retryable || job.attempts() >= 3) {
            terminal(
                    job.id(),
                    Status.FAILED,
                    "Не удалось выполнить расчёт. Проверьте данные и повторите анализ");
            return;
        }
        Instant ready = Instant.now().plusSeconds(2L << job.attempts());
        jobs.queueRetry(job.id(), ready);
        log.info("event=analysis_retry job={} attempt={} readyAt={}", job.id(), job.attempts(), ready);
    }

    private boolean currentAttempt(Job job, Claim claim) {
        return job != null
                && job.status() == Status.RUNNING
                && claim.lease().equals(jobs.lease(job.id()));
    }

    private boolean consentValid(UUID user, UUID id) {
        return consents.findByUserIdAndPurpose(user, Purpose.DATA_ANALYSIS)
                .filter(c -> c.granted && c.updatedAt.equals(jobs.consentAt(id)))
                .isPresent();
    }

    private ConsentPreference currentConsent(UUID user) {
        return consents.findByUserIdAndPurpose(user, Purpose.DATA_ANALYSIS)
                .filter(c -> c.granted)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.FORBIDDEN,
                                        "Для анализа требуется действующее согласие"));
    }

    private void lockUser(UUID user) {
        users.lockById(user)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.UNAUTHORIZED, "Учётная запись недоступна"));
    }

    private void terminal(UUID id, Status status, String error) {
        jobs.finish(id, status, error);
        log.info("event=analysis_transition job={} status={}", id, status);
    }

    private static ResponseStatusException bad(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
