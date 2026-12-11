package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import by.bsuir.kyrsach4.ConsentPreference.Purpose;
import by.bsuir.kyrsach4.PublicationRepository.Sort;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class CatalogStore {
    private final CatalogRepository sources;
    private final PublicationRepository publications;
    private final UserRepository users;
    private final ConsentService consents;
    private final AuditRepository audit;

    CatalogStore(CatalogRepository sources, PublicationRepository publications, UserRepository users,
                 ConsentService consents, AuditRepository audit) {
        this.sources = sources;
        this.publications = publications;
        this.users = users;
        this.consents = consents;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<Source> list(UUID user) {
        return sources.list(user);
    }

    @Transactional(readOnly = true)
    public Source owned(UUID user, UUID source) {
        return sources.owned(user, source)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Источник не найден"));
    }

    @Transactional
    public Changes save(UUID user, Snapshot snapshot, UUID existingId, Purpose purpose, AuditEvent.Action action) {
        lockUser(user);
        consents.requireGranted(user, purpose);
        Origin origin = snapshot.origin();
        String key = CatalogRepository.digest(String.join("\u0000", snapshot.kind().name(), snapshot.datasetKind(),
                origin.platform(), origin.authority(), origin.profileExternalId()));

        UUID id;
        if (existingId != null) {
            Source existing = owned(user, existingId);
            if (existing.kind() != snapshot.kind() || !existing.platform().equals(origin.platform())
                    || !existing.authority().equals(origin.authority())
                    || !existing.profileExternalId().equals(origin.profileExternalId())) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Платформа вернула другой профиль");
            }
            id = existing.id();
            sources.updateExternal(user, id, snapshot);
        } else {
            var existing = sources.byIdentity(user, key);
            if (existing.isEmpty()) {
                id = sources.insert(user, key, snapshot);
            } else {
                id = existing.get().id();
                if (snapshot.kind() == Kind.EXTERNAL) {
                    sources.updateExternal(user, id, snapshot);
                }
            }
        }

        PublicationRepository.Counts saved = publications.save(id, snapshot.posts());
        audit.save(new AuditEvent(user, action, purpose, Instant.now()));
        return new Changes(owned(user, id), saved.inserted(), saved.updated(), saved.unchanged());
    }

    @Transactional
    public void delete(UUID user, UUID source) {
        lockUser(user);
        owned(user, source);
        sources.delete(user, source);
        audit.save(new AuditEvent(user, AuditEvent.Action.SOURCE_DELETED, null, Instant.now()));
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Page posts(UUID user, UUID source, Filter filter, Sort sort, int page, int size) {
        owned(user, source);
        return publications.list(source, filter, sort, page, size);
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Summary summary(UUID user, UUID source, Filter filter) {
        owned(user, source);
        return publications.summary(source, filter);
    }

    private void lockUser(UUID user) {
        // Consent changes lock the same owner, so a revocation and an import cannot commit past each other.
        users.lockById(user).orElseThrow(
                () -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Учётная запись недоступна"));
    }
}
