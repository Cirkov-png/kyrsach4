package by.bsuir.kyrsach4;

import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.UUID;

@Service
class AccountDeletionService {
    private final UserRepository users;
    private final AuditRepository audit;
    private final PasswordEncoder passwords;

    AccountDeletionService(UserRepository users, AuditRepository audit, PasswordEncoder passwords) {
        this.users = users;
        this.audit = audit;
        this.passwords = passwords;
    }

    @Transactional
    public void delete(UUID id, String password) {
        UserAccount user =
                users.lockById(id)
                        .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED));
        if (password == null
                || password.getBytes(StandardCharsets.UTF_8).length > 72
                || !passwords.matches(password, user.passwordHash))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пароль не подтверждён");
        audit.saveAndFlush(
                new AuditEvent(id, AuditEvent.Action.ACCOUNT_DELETED, null, Instant.now()));
        users.delete(user);
        users.flush();
    }
}
