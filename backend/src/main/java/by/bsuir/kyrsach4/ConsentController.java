package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.ConsentPreference.Purpose;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import java.util.List;
import java.util.UUID;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/consents")
class ConsentController {
    record ConsentRequest(@NotNull Boolean granted) {}

    private final ConsentService consents;

    ConsentController(ConsentService consents) {
        this.consents = consents;
    }

    @GetMapping
    List<ConsentService.Preference> list(JwtAuthenticationToken principal) {
        return consents.list(UUID.fromString(principal.getName()));
    }

    @PutMapping("/{purpose}")
    ConsentService.Preference update(JwtAuthenticationToken principal, @PathVariable Purpose purpose,
                                     @Valid @RequestBody ConsentRequest request) {
        return consents.update(UUID.fromString(principal.getName()), purpose, request.granted());
    }
}
