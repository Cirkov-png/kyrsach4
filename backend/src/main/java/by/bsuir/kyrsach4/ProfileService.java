package by.bsuir.kyrsach4;

import java.time.Instant;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class ProfileService {
    private final UserRepository users;
    private final AuditRepository audit;

    ProfileService(UserRepository users, AuditRepository audit) {
        this.users = users;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public ProfileController.UserResponse profile(UUID userId) {
        return ProfileController.UserResponse.from(users.findById(userId).orElseThrow(ProfileService::unavailable));
    }

    @Transactional
    public ProfileController.UserResponse update(UUID userId, String displayName) {
        UserAccount user = users.lockById(userId).orElseThrow(ProfileService::unavailable);
        String name = displayName.strip();
        if (!name.equals(user.displayName)) {
            user.displayName = name;
            audit.save(new AuditEvent(userId, AuditEvent.Action.PROFILE_UPDATED, null, Instant.now()));
        }
        return ProfileController.UserResponse.from(user);
    }

    private static ResponseStatusException unavailable() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Учётная запись недоступна");
    }
}
