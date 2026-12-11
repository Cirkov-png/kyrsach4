package by.bsuir.kyrsach4;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;

interface ConsentRepository extends JpaRepository<ConsentPreference, UUID> {
    List<ConsentPreference> findAllByUserId(UUID userId);
    Optional<ConsentPreference> findByUserIdAndPurpose(UUID userId, ConsentPreference.Purpose purpose);
}
