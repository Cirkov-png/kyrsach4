package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class AnalysisData {
    private AnalysisData() {}

    enum Status {
        QUEUED,
        RUNNING,
        COMPLETED,
        FAILED,
        CANCELLED
    }

    record Options(UUID sourceId, OffsetDateTime from, OffsetDateTime to, int maxClusters) {
        static Options parse(JsonNode body) {
            try {
                if (!body.isObject()) throw new IllegalArgumentException();
                Set<String> allowed = Set.of("sourceId", "from", "to", "maxClusters");
                body.fieldNames()
                        .forEachRemaining(
                                key -> {
                                    if (!allowed.contains(key))
                                        throw new IllegalArgumentException();
                                });
                if (!body.path("sourceId").isTextual()) throw new IllegalArgumentException();
                UUID source = UUID.fromString(body.path("sourceId").textValue());
                JsonNode clusters = body.get("maxClusters");
                int k = 5;
                if (clusters != null) {
                    if (!clusters.isIntegralNumber() || !clusters.canConvertToInt())
                        throw new IllegalArgumentException();
                    k = clusters.intValue();
                }
                if (k < 2 || k > 8) throw new IllegalArgumentException();
                OffsetDateTime from = date(body.get("from"));
                OffsetDateTime to = date(body.get("to"));
                if (from != null && to != null && !from.isBefore(to))
                    throw new IllegalArgumentException();
                return new Options(source, from, to, k);
            } catch (IllegalArgumentException | java.time.DateTimeException ex) {
                throw new ResponseStatusException(
                        HttpStatus.BAD_REQUEST,
                        "Проверьте источник, период и число групп (от 2 до 8)");
            }
        }

        private static OffsetDateTime date(JsonNode node) {
            if (node == null || node.isNull()) return null;
            if (!node.isTextual()) throw new IllegalArgumentException();
            return OffsetDateTime.parse(node.textValue());
        }
    }

    record Job(
            UUID id,
            UUID sourceId,
            String sourceName,
            String platform,
            String datasetKind,
            boolean partial,
            Status status,
            Instant createdAt,
            Instant startedAt,
            Instant finishedAt,
            int attempts,
            Instant from,
            Instant to,
            int maxClusters,
            String error,
            JsonNode result) {
        // Additive metadata; the saved compute payload and legacy partial flag remain unchanged.
        public String getCoverage() {
            return partial ? "PARTIAL" : "UNKNOWN";
        }
    }

    record Page(List<Job> items, int page, int size, long total) {}

    record Claim(UUID id, UUID user, UUID lease, String input, int sampleCount, boolean partial) {}

    record Event(UUID id, UUID job, long generation, int attempts) {}
}
