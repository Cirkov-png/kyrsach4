package by.bsuir.kyrsach4;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class AuthService {
    record SessionResult(AuthController.SessionResponse response, String refreshToken, Instant refreshExpiry) {}

    private final UserRepository users;
    private final RoleRepository roles;
    private final SessionRepository sessions;
    private final AuditRepository audit;
    private final SessionTokens tokens;
    private final PasswordEncoder passwords;
    private final String dummyPasswordHash;

    AuthService(UserRepository users, RoleRepository roles, SessionRepository sessions, AuditRepository audit,
                SessionTokens tokens, PasswordEncoder passwords) {
        this.users = users;
        this.roles = roles;
        this.sessions = sessions;
        this.audit = audit;
        this.tokens = tokens;
        this.passwords = passwords;
        this.dummyPasswordHash = passwords.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public SessionResult register(String email, String password, String displayName) {
        int size = password.getBytes(StandardCharsets.UTF_8).length;
        if (size < 10 || size > 72) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Пароль должен занимать от 10 до 72 байтов UTF-8");
        }
        String normalizedEmail = normalizeEmail(email);
        if (users.existsByEmail(normalizedEmail)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Учётная запись с такой почтой уже существует");
        }
        Instant now = Instant.now();
        ApplicationRole role = roles.findById("USER").orElseThrow();
        UserAccount user = users.save(new UserAccount(normalizedEmail, passwords.encode(password),
                displayName.strip(), now, role));
        return startSession(user, AuditEvent.Action.ACCOUNT_REGISTERED, now);
    }

    @Transactional
    public SessionResult login(String email, String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > 72) {
            throw invalidCredentials();
        }
        UserAccount user = users.findByEmail(normalizeEmail(email)).orElse(null);
        boolean passwordMatches = passwords.matches(password, user == null ? dummyPasswordHash : user.passwordHash);
        if (user == null || !passwordMatches) {
            throw invalidCredentials();
        }
        return startSession(user, AuditEvent.Action.LOGIN, Instant.now());
    }

    @Transactional
    public SessionResult refresh(String token) {
        Instant now = Instant.now();
        RefreshSession session = lookupSession(token);
        if (session == null || !session.activeAt(now)) {
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Сессия истекла или завершена");
        }
        UserAccount user = users.findById(session.userId).orElseThrow();
        String replacement = tokens.newRefreshToken();
        session.tokenHash = tokens.hashRefreshToken(replacement);
        audit.save(new AuditEvent(user.id, AuditEvent.Action.SESSION_REFRESHED, null, now));
        return response(user, session, replacement, now);
    }

    @Transactional
    public void logout(String token) {
        RefreshSession session = lookupSession(token);
        Instant now = Instant.now();
        if (session != null && session.activeAt(now)) {
            session.revokedAt = now;
            audit.save(new AuditEvent(session.userId, AuditEvent.Action.LOGOUT, null, now));
        }
    }

    private RefreshSession lookupSession(String token) {
        if (!tokens.validRefreshFormat(token)) {
            return null;
        }
        return sessions.findByTokenHash(tokens.hashRefreshToken(token)).orElse(null);
    }

    private SessionResult startSession(UserAccount user, AuditEvent.Action action, Instant now) {
        String token = tokens.newRefreshToken();
        RefreshSession session = sessions.save(new RefreshSession(
                user.id, tokens.hashRefreshToken(token), now, now.plus(SessionTokens.SESSION_TTL)));
        audit.save(new AuditEvent(user.id, action, null, now));
        return response(user, session, token, now);
    }

    private SessionResult response(UserAccount user, RefreshSession session, String token, Instant now) {
        return new SessionResult(new AuthController.SessionResponse(
                tokens.accessToken(user, session, now), ProfileController.UserResponse.from(user)),
                token, session.expiresAt);
    }

    private static String normalizeEmail(String email) {
        return email.strip().toLowerCase(Locale.ROOT);
    }

    private static ResponseStatusException invalidCredentials() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Неверная почта или пароль");
    }
}
