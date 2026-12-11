package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;

import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Set;

final class AnalysisResultValidator {
    private static final Set<String> METRICS = Set.of("likes", "replies", "reposts");
    private static final Set<String> FEATURES = Set.of("textLength", "hourUtc", "hashtagCount");

    private AnalysisResultValidator() {}

    static boolean valid(JsonNode r, AnalysisData.Claim claim) {
        try {
            if (!r.isObject()
                    || !integer(r.path("schemaVersion"), 1, 1)
                    || !text(r.path("algorithmVersion"), 50)
                    || !claim.id().toString().equals(r.path("jobId").asText())) return false;
            JsonNode sample = r.path("sample");
            int n = claim.sampleCount();
            if (!integer(sample.path("count"), n, n)
                    || !integer(sample.path("textCount"), 0, n)
                    || !sample.path("synthetic").isBoolean()
                    || !sample.path("partial").isBoolean()
                    || sample.path("partial").booleanValue() != claim.partial()) return false;
            if (!sample.path("from").isTextual()
                    || !sample.path("to").isTextual()
                    || Instant.parse(sample.path("from").textValue())
                            .isAfter(Instant.parse(sample.path("to").textValue()))) return false;
            JsonNode overview = r.path("overview");
            if (!nullable(overview.path("averageTextLength"), 0, 50000)
                    || !nullable(overview.path("medianTextLength"), 0, 50000)
                    || !number(overview.path("postsPerDay"), 0, 1000)) return false;
            for (String key : METRICS) {
                JsonNode v = overview.path("metrics").path(key),
                        available = sample.path("metricsAvailable").path(key);
                if (!integer(available, 0, n)
                        || !integer(v.path("available"), available.asInt(), available.asInt())
                        || !v.path("total").isTextual()
                        || !v.path("total").textValue().matches("[0-9]{1,30}")
                        || !nullable(v.path("mean"), 0, 9007199254740991d)
                        || (available.asInt() == 0) != v.path("mean").isNull()) return false;
            }
            JsonNode activity = r.path("activity");
            if (!activity.isArray() || activity.isEmpty() || activity.size() > n) return false;
            Set<String> days = new HashSet<>();
            long postCount = 0;
            for (JsonNode day : activity) {
                if (!day.path("date").isTextual()
                        || !days.add(day.path("date").textValue())
                        || !integer(day.path("count"), 1, n)) return false;
                LocalDate.parse(day.path("date").textValue());
                postCount += day.path("count").longValue();
                for (String metric : METRICS) {
                    JsonNode total = day.path(metric);
                    if (!total.isNull()
                            && (!total.isTextual() || !total.textValue().matches("[0-9]{1,30}")))
                        return false;
                }
            }
            if (postCount != n) return false;
            JsonNode correlations = r.path("correlations");
            if (!correlations.isArray() || correlations.size() > 9) return false;
            Set<String> pairs = new HashSet<>();
            for (JsonNode c : correlations) {
                if (!FEATURES.contains(c.path("feature").asText())
                        || !METRICS.contains(c.path("metric").asText())
                        || !pairs.add(c.path("feature").asText() + ":" + c.path("metric").asText())
                        || !integer(c.path("n"), 5, n)
                        || !number(c.path("rho"), -1, 1)
                        || !number(c.path("pValue"), 0, 1)
                        || !number(c.path("qValue"), 0, 1)
                        || !c.path("significant").isBoolean()
                        || c.path("significant").booleanValue()
                                != (c.path("qValue").doubleValue() <= 0.05)) return false;
            }
            JsonNode clusters = r.path("clusters"), items = clusters.path("items");
            if (!items.isArray() || items.size() > 8) return false;
            if (clusters.path("status").asText().equals("insufficient_data")) {
                if (!clusters.path("silhouette").isNull()
                        || !clusters.path("selectedK").isNull()
                        || !items.isEmpty()) return false;
            } else if (clusters.path("status").asText().equals("available")) {
                int k = clusters.path("selectedK").asInt();
                if (!integer(clusters.path("selectedK"), 2, 8)
                        || items.size() != k
                        || !number(clusters.path("silhouette"), -1, 1)) return false;
                Set<Integer> indexes = new HashSet<>();
                long total = 0;
                for (JsonNode item : items) {
                    if (!integer(item.path("index"), 0, k - 1)
                            || !indexes.add(item.path("index").intValue())
                            || !integer(item.path("size"), 1, n)
                            || !nullable(item.path("averageLikes"), 0, 9007199254740991d)
                            || !item.path("terms").isArray()
                            || item.path("terms").size() > 30) return false;
                    total += item.path("size").longValue();
                    // NFKC can expand valid input tokens; the HTTP byte cap bounds the entire
                    // report.
                    for (JsonNode term : item.path("terms"))
                        if (!text(term, 8 * 1024 * 1024)) return false;
                }
                if (total > sample.path("textCount").longValue()) return false;
            } else return false;
            if (!r.path("warnings").isArray() || r.path("warnings").size() > 100) return false;
            for (JsonNode warning : r.path("warnings")) if (!text(warning, 5000)) return false;
            return true;
        } catch (RuntimeException ex) {
            return false;
        }
    }

    private static boolean text(JsonNode v, int max) {
        return v.isTextual() && !v.textValue().isBlank() && v.textValue().length() <= max;
    }

    private static boolean integer(JsonNode v, long min, long max) {
        return v.isIntegralNumber()
                && v.canConvertToLong()
                && v.longValue() >= min
                && v.longValue() <= max;
    }

    private static boolean number(JsonNode v, double min, double max) {
        return v.isNumber()
                && Double.isFinite(v.doubleValue())
                && v.doubleValue() >= min
                && v.doubleValue() <= max;
    }

    private static boolean nullable(JsonNode v, double min, double max) {
        return v.isNull() || number(v, min, max);
    }
}
