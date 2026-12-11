package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.ConsentPreference.Purpose;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
class ConsentService {
    private static final String POLICY_VERSION = "1.0";

    record Preference(Purpose purpose, boolean granted, String policyVersion, Instant updatedAt) {
        static Preference current(Purpose purpose, ConsentPreference preference) {
            if (preference == null) {
                return new Preference(purpose, false, null, null);
            }
            return new Preference(
                    purpose, preference.granted, preference.policyVersion, preference.updatedAt);
        }
    }

    private final UserRepository users;
    private final ConsentRepository consents;
    private final AuditRepository audit;
    private final AnalysisRepository analyses;

    ConsentService(
            UserRepository users,
            ConsentRepository consents,
            AuditRepository audit,
            AnalysisRepository analyses) {
        this.users = users;
        this.consents = consents;
        this.audit = audit;
        this.analyses = analyses;
    }

    @Transactional(readOnly = true)
    public List<Preference> list(UUID userId) {
        Map<Purpose, ConsentPreference> stored =
                consents.findAllByUserId(userId).stream()
                        .collect(Collectors.toMap(row -> row.purpose, Function.identity()));
        return Arrays.stream(Purpose.values())
                .map(purpose -> Preference.current(purpose, stored.get(purpose)))
                .toList();
    }

    @Transactional
    public Preference update(UUID userId, Purpose purpose, boolean granted) {
        // Serialize changes for this user, including first-time creation of the consent row.
        users.lockById(userId)
                .orElseThrow(
                        () ->
                                new ResponseStatusException(
                                        HttpStatus.UNAUTHORIZED, "Учётная запись недоступна"));
        ConsentPreference stored = consents.findByUserIdAndPurpose(userId, purpose).orElse(null);
        if ((stored == null && !granted) || (stored != null && stored.granted == granted)) {
            return Preference.current(purpose, stored);
        }
        ConsentPreference row = stored == null ? new ConsentPreference(userId, purpose) : stored;
        row.granted = granted;
        row.policyVersion = POLICY_VERSION;
        row.updatedAt = Instant.now().truncatedTo(ChronoUnit.MICROS);
        consents.save(row);
        if (purpose == Purpose.DATA_ANALYSIS && !granted) {
            analyses.cancelForUser(userId);
        }
        audit.save(
                new AuditEvent(
                        userId,
                        granted
                                ? AuditEvent.Action.CONSENT_GRANTED
                                : AuditEvent.Action.CONSENT_REVOKED,
                        purpose,
                        row.updatedAt));
        return Preference.current(purpose, row);
    }

    @Transactional(readOnly = true)
    public void requireGranted(UUID userId, Purpose purpose) {
        boolean granted =
                consents.findByUserIdAndPurpose(userId, purpose)
                        .filter(row -> row.granted)
                        .isPresent();
        if (!granted) {
            throw new ResponseStatusException(
                    HttpStatus.FORBIDDEN, "Для операции требуется действующее согласие");
        }
    }
}
