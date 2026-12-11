package by.bsuir.kyrsach4;

import jakarta.persistence.*;
import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "consents")
class ConsentPreference {
    enum Purpose {
        EXTERNAL_DATA_IMPORT, DATA_ANALYSIS
    }

    @Id
    UUID id;
    @Column(name = "user_id")
    UUID userId;
    @Enumerated(EnumType.STRING)
    Purpose purpose;
    boolean granted;
    @Column(name = "policy_version")
    String policyVersion;
    @Column(name = "updated_at")
    Instant updatedAt;

    protected ConsentPreference() {}

    ConsentPreference(UUID userId, Purpose purpose) {
        this.id = UUID.randomUUID();
        this.userId = userId;
        this.purpose = purpose;
    }
}
