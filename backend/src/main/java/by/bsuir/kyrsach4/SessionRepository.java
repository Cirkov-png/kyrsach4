package by.bsuir.kyrsach4;

import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;

interface SessionRepository extends JpaRepository<RefreshSession, UUID> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<RefreshSession> findByTokenHash(String tokenHash);

    @Query("""
            select u from UserAccount u where u.id = :userId and exists (
            select s.id from RefreshSession s where s.id = :sid and s.userId = u.id and s.revokedAt is null and s.expiresAt > :now)
            """)
    Optional<UserAccount> findActiveUser(UUID sid, UUID userId, Instant now);
}
