package by.bsuir.kyrsach4;

import jakarta.persistence.*;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "audit_events")
class AuditEvent {
    enum Action {
        ACCOUNT_REGISTERED,
        LOGIN,
        SESSION_REFRESHED,
        LOGOUT,
        PROFILE_UPDATED,
        CONSENT_GRANTED,
        CONSENT_REVOKED,
        ARCHIVE_IMPORTED,
        SOURCE_CONNECTED,
        SOURCE_SYNCED,
        SOURCE_DELETED,
        ANALYSIS_CREATED,
        ANALYSIS_COMPLETED,
        ANALYSIS_CANCELLED,
        ACCOUNT_DELETED
    }

    @Id UUID id;

    @Column(name = "actor_id")
    UUID actorId;

    @Enumerated(EnumType.STRING)
    Action action;

    @Enumerated(EnumType.STRING)
    ConsentPreference.Purpose purpose;

    @Column(name = "created_at")
    Instant createdAt;

    protected AuditEvent() {}

    AuditEvent(UUID actorId, Action action, ConsentPreference.Purpose purpose, Instant createdAt) {
        this.id = UUID.randomUUID();
        this.actorId = actorId;
        this.action = action;
        this.purpose = purpose;
        this.createdAt = createdAt;
    }
}
