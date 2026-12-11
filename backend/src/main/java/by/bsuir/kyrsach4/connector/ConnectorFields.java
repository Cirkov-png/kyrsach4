package by.bsuir.kyrsach4.connector;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashSet;
import java.util.List;

final class ConnectorFields {
    private static final long MAX_COUNTER = 9_007_199_254_740_991L;

    private ConnectorFields() {}

    static String text(JsonNode node, int limit) {
        return node.isTextual() && node.textValue().length() <= limit ? node.textValue() : null;
    }

    static String displayName(JsonNode node, String handle) {
        String name = text(node, 255);
        return name == null || name.isBlank() ? handle : name.strip();
    }

    static Instant publishedAt(JsonNode node, Instant observedAt) {
        String value = text(node, 64);
        if (value == null) {
            return null;
        }
        try {
            Instant published = Instant.parse(value);
            return published.isAfter(observedAt) ? null : published;
        } catch (DateTimeParseException ignored) {
            return null;
        }
    }

    static String language(JsonNode node) {
        String value = text(node, 35);
        return value != null && value.matches("[a-zA-Z]{2,8}(?:-[a-zA-Z0-9]{1,8})*") ? value : null;
    }

    static Long counter(JsonNode node) {
        if (node.isIntegralNumber() && node.canConvertToLong()) {
            long value = node.longValue();
            if (value >= 0 && value <= MAX_COUNTER) {
                return value;
            }
        }
        return null;
    }

    static List<String> tags(List<JsonNode> nodes) {
        var tags = new LinkedHashSet<String>();
        for (JsonNode node : nodes) {
            String tag = text(node, 100);
            if (tag != null && tag.matches("[^\\s\\p{Z}#]+")) {
                tags.add(tag);
            }
            if (tags.size() == 100) {
                break;
            }
        }
        return List.copyOf(tags);
    }
}
