package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import by.bsuir.kyrsach4.PublicationRepository.Sort;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/sources")
class SourceController {
    record ConnectRequest(@NotBlank @Size(max = 10) String platform,
                          @NotBlank @Size(max = 253) String handle, @NotNull Boolean confirmOwnership) {}

    private final CatalogStore catalog;
    private final SourceService sources;

    SourceController(CatalogStore catalog, SourceService sources) {
        this.catalog = catalog;
        this.sources = sources;
    }

    @GetMapping
    List<Source> list(JwtAuthenticationToken token) {
        return catalog.list(user(token));
    }

    @PostMapping(path = "/import", consumes = MediaType.APPLICATION_JSON_VALUE)
    Changes importArchive(JwtAuthenticationToken token, HttpServletRequest request,
                          @RequestHeader(name = "X-Data-Authorized", required = false) String confirmation) throws IOException {
        if (request.getContentLengthLong() > ArchiveDecoder.MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Размер архива превышает 5 МиБ");
        }
        return sources.importArchive(user(token), request.getInputStream(), "1".equals(confirmation));
    }

    @PostMapping(path = "/connect", consumes = MediaType.APPLICATION_JSON_VALUE)
    Changes connect(JwtAuthenticationToken token, @Valid @RequestBody ConnectRequest request) {
        return sources.connect(user(token), request.platform(), request.handle(), request.confirmOwnership());
    }

    @PostMapping("/{id}/sync")
    Changes sync(JwtAuthenticationToken token, @PathVariable UUID id) {
        return sources.sync(user(token), id);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(JwtAuthenticationToken token, @PathVariable UUID id) {
        catalog.delete(user(token), id);
    }

    @GetMapping("/{id}/posts")
    Page posts(JwtAuthenticationToken token, @PathVariable UUID id,
               @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "20") int size,
               @RequestParam(defaultValue = "newest") Sort sort,
               @RequestParam(required = false) String q, @RequestParam(required = false) String from,
               @RequestParam(required = false) String to) {
        if (page < 0 || size < 1 || size > 100) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Номер страницы должен быть неотрицательным, размер от 1 до 100");
        }
        return catalog.posts(user(token), id, filter(q, from, to), sort, page, size);
    }

    @GetMapping("/{id}/summary")
    Summary summary(JwtAuthenticationToken token, @PathVariable UUID id,
                    @RequestParam(required = false) String q, @RequestParam(required = false) String from,
                    @RequestParam(required = false) String to) {
        return catalog.summary(user(token), id, filter(q, from, to));
    }

    private static UUID user(JwtAuthenticationToken token) {
        return UUID.fromString(token.getName());
    }

    private static Filter filter(String query, String from, String to) {
        if (query != null && (query.length() > 200 || query.indexOf('\u0000') >= 0)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Поиск должен содержать не более 200 символов");
        }
        OffsetDateTime start = parseTime(from);
        OffsetDateTime end = parseTime(to);
        if (start != null && end != null && !start.isBefore(end)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Начало периода должно предшествовать концу");
        }
        return new Filter(query == null || query.isBlank() ? null : query.strip(), start, end);
    }

    private static OffsetDateTime parseTime(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            OffsetDateTime parsed = OffsetDateTime.parse(value);
            if (parsed.getYear() < 1 || parsed.getYear() > 9999) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Год фильтра вне поддерживаемого диапазона");
            }
            return parsed;
        } catch (DateTimeParseException ex) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Укажите дату фильтра с часовым поясом");
        }
    }
}
