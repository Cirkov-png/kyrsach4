package by.bsuir.kyrsach4;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuditController {
    record AuditResponse(UUID id, UUID actorId, AuditEvent.Action action,
                         ConsentPreference.Purpose purpose, Instant createdAt) {}

    private final AuditRepository audit;

    AuditController(AuditRepository audit) {
        this.audit = audit;
    }

    @GetMapping("/api/admin/audit")
    List<AuditResponse> latest() {
        return audit.findAll(PageRequest.of(0, 50, Sort.by(Sort.Direction.DESC, "createdAt", "id"))).stream()
                .map(row -> new AuditResponse(row.id, row.actorId, row.action, row.purpose, row.createdAt))
                .toList();
    }
}
