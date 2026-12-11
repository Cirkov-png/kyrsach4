package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.AnalysisData.*;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

@RestController
@RequestMapping("/api/analyses")
class AnalysisController {
    private final AnalysisService analyses;
    private final AnalysisRepository json;

    AnalysisController(AnalysisService analyses, AnalysisRepository json) {
        this.analyses = analyses;
        this.json = json;
    }

    @PostMapping
    ResponseEntity<Job> create(JwtAuthenticationToken token, @RequestBody JsonNode body) {
        return ResponseEntity.accepted().body(analyses.create(user(token), Options.parse(body)));
    }

    @GetMapping
    Page list(
            JwtAuthenticationToken token,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return analyses.list(user(token), page, size);
    }

    @GetMapping("/{id}")
    Job get(JwtAuthenticationToken token, @PathVariable UUID id) {
        return analyses.get(user(token), id);
    }

    @PostMapping("/{id}/cancel")
    Job cancel(JwtAuthenticationToken token, @PathVariable UUID id) {
        return analyses.cancel(user(token), id);
    }

    @GetMapping("/{id}/export")
    ResponseEntity<byte[]> export(
            JwtAuthenticationToken token,
            @PathVariable UUID id,
            @RequestParam(defaultValue = "json") String format) {
        Job job = analyses.get(user(token), id);
        if (job.status() != Status.COMPLETED || job.result() == null)
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Отчёт ещё не готов");
        if (!format.equals("json") && !format.equals("csv"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Поддерживаются JSON и CSV");
        String text =
                format.equals("csv")
                        ? ReportExport.csv(job.sourceName(), job.result())
                        : json.encode(job);
        return ResponseEntity.ok()
                .header(
                        HttpHeaders.CONTENT_DISPOSITION,
                        "attachment; filename=analysis-" + id + "." + format)
                .header(HttpHeaders.CACHE_CONTROL, "no-store")
                .contentType(
                        format.equals("csv")
                                ? new MediaType("text", "csv", StandardCharsets.UTF_8)
                                : MediaType.APPLICATION_JSON)
                .body(text.getBytes(StandardCharsets.UTF_8));
    }

    private static UUID user(JwtAuthenticationToken token) {
        return UUID.fromString(token.getName());
    }
}
