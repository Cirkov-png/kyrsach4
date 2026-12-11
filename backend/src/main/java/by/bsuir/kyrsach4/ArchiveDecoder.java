package by.bsuir.kyrsach4;

import by.bsuir.kyrsach4.CatalogData.*;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectReader;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class ArchiveDecoder {
    static final int MAX_BYTES = 5 * 1024 * 1024;
    static final long MAX_COUNTER = 9_007_199_254_740_991L;
    private static final Pattern AUTHORITY = Pattern.compile("[a-z0-9]+(?:[.-][a-z0-9]+)*");
    private static final Pattern OFFSET_DATE_TIME = Pattern.compile(
            "[0-9]{4}-[0-9]{2}-[0-9]{2}[Tt][0-9]{2}:[0-9]{2}:[0-9]{2}(?:\\.[0-9]{1,9})?(?:[Zz]|[+-][0-9]{2}:[0-9]{2})");
    private final ObjectReader json;

    ArchiveDecoder(ObjectMapper mapper) {
        json = mapper.readerFor(JsonNode.class)
                .with(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
                .with(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
    }

    Snapshot decode(InputStream input, boolean authorized) {
        byte[] bytes;
        try {
            bytes = input.readNBytes(MAX_BYTES + 1);
        } catch (IOException ex) {
            throw invalid("Не удалось прочитать архив");
        }
        if (bytes.length > MAX_BYTES) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "Размер архива превышает 5 МиБ");
        }
        JsonNode archive;
        try {
            String text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString();
            if (text.startsWith("\uFEFF")) {
                text = text.substring(1);
            }
            archive = json.readValue(text);
        } catch (IOException ex) {
            throw invalid("Архив должен содержать один корректный JSON-объект в UTF-8");
        }
        requireFields(archive, "архив", "schemaVersion", "datasetKind", "origin", "posts");
        JsonNode version = archive.get("schemaVersion");
        if (!version.isIntegralNumber() || !version.canConvertToInt() || version.intValue() != 1) {
            throw invalid("Поддерживается версия схемы 1");
        }
        String datasetKind = choice(archive.get("datasetKind"), "datasetKind", Set.of("personal", "synthetic"));
        if (datasetKind.equals("personal") && !authorized) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Подтвердите право на обработку данных архива");
        }
        JsonNode origin = archive.get("origin");
        requireFields(origin, "origin", "platform", "authority", "profileExternalId");
        String platform = choice(origin.get("platform"), "origin.platform", Set.of("archive", "bluesky", "mastodon"));
        String authority = string(origin.get("authority"), "origin.authority", 1, 253);
        if (!AUTHORITY.matcher(authority).matches()) {
            throw invalid("Неверное значение origin.authority");
        }
        String profileId = identifier(origin.get("profileExternalId"), "origin.profileExternalId");
        JsonNode posts = archive.get("posts");
        if (!posts.isArray() || posts.isEmpty() || posts.size() > 10_000) {
            throw invalid("Архив должен содержать от 1 до 10000 публикаций");
        }
        List<Publication> records = new ArrayList<>(posts.size());
        Set<String> seen = new HashSet<>();
        for (int i = 0; i < posts.size(); i++) {
            Publication record = publication(posts.get(i), "posts[" + (i + 1) + "]");
            if (!seen.add(record.externalId())) {
                throw invalid("Архив содержит повторяющийся идентификатор публикации");
            }
            records.add(record);
        }
        return new Snapshot(Kind.ARCHIVE, new Origin(platform, authority, profileId),
                shorten(profileId, 120), datasetKind, null, null, false, List.copyOf(records));
    }

    private Publication publication(JsonNode row, String path) {
        requireFields(row, path, "externalId", "publishedAt", "text", "language", "hashtags", "metricsObservedAt", "metrics");
        Instant published = date(row.get("publishedAt"), path + ".publishedAt");
        JsonNode moment = row.get("metricsObservedAt");
        Instant observed = moment.isNull() ? null : date(moment, path + ".metricsObservedAt");
        JsonNode counters = row.get("metrics");
        requireFields(counters, path + ".metrics", "likes", "replies", "reposts");
        Metrics metrics = new Metrics(counter(counters.get("likes"), path + ".metrics.likes"),
                counter(counters.get("replies"), path + ".metrics.replies"),
                counter(counters.get("reposts"), path + ".metrics.reposts"));
        if (observed != null && observed.isBefore(published) || observed == null && metrics.hasValues()) {
            throw invalid("Проверьте время измерения счётчиков в " + path);
        }
        JsonNode lang = row.get("language");
        return new Publication(identifier(row.get("externalId"), path + ".externalId"),
                published.truncatedTo(ChronoUnit.MICROS), string(row.get("text"), path + ".text", 0, 50_000),
                lang.isNull() ? null : string(lang, path + ".language", 2, 35),
                tags(row.get("hashtags"), path + ".hashtags"),
                observed == null ? null : observed.truncatedTo(ChronoUnit.MICROS), metrics);
    }

    private List<String> tags(JsonNode values, String name) {
        if (values.isNull()) {
            return null;
        }
        if (!values.isArray() || values.size() > 100) {
            throw invalid("Неверное значение " + name);
        }
        Set<String> result = new HashSet<>();
        for (JsonNode value : values) {
            String tag = string(value, name, 1, 100);
            if (tag.indexOf('#') >= 0 || containsWhitespace(tag) || !result.add(tag)) {
                throw invalid("Недопустимый или повторяющийся тег в " + name);
            }
        }
        return result.stream().sorted().toList();
    }

    private static Long counter(JsonNode value, String name) {
        if (value.isNull()) {
            return null;
        }
        if (!value.isIntegralNumber() || !value.canConvertToLong()
                || value.longValue() < 0 || value.longValue() > MAX_COUNTER) {
            throw invalid("Недопустимый счётчик " + name);
        }
        return value.longValue();
    }

    private static String identifier(JsonNode value, String name) {
        String id = string(value, name, 1, 1024);
        if (containsWhitespace(id) || id.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("Недопустимый идентификатор " + name);
        }
        return id;
    }

    private static boolean containsWhitespace(String text) {
        return text.codePoints().anyMatch(cp -> Character.isWhitespace(cp) || Character.isSpaceChar(cp));
    }

    private static String choice(JsonNode node, String name, Set<String> values) {
        if (!node.isTextual() || !values.contains(node.textValue())) {
            throw invalid("Недопустимое значение " + name);
        }
        return node.textValue();
    }

    private static String string(JsonNode value, String name, int min, int max) {
        if (!value.isTextual()) {
            throw invalid("Ожидалась строка в " + name);
        }
        String text = value.textValue();
        int len = text.codePointCount(0, text.length());
        if (len < min || len > max || text.codePoints().anyMatch(cp -> cp == 0 || cp >= 0xD800 && cp <= 0xDFFF)) {
            throw invalid("Недопустимая строка в " + name);
        }
        return text;
    }

    private static Instant date(JsonNode value, String name) {
        if (!value.isTextual() || !OFFSET_DATE_TIME.matcher(value.textValue()).matches()) {
            throw invalid("Укажите дату с часовым поясом в " + name);
        }
        try {
            return OffsetDateTime.parse(value.textValue()).toInstant();
        } catch (DateTimeParseException ex) {
            throw invalid("Неверная дата в " + name);
        }
    }

    private static void requireFields(JsonNode node, String where, String... fields) {
        if (node == null || !node.isObject() || node.size() != fields.length) {
            throw invalid("Проверьте обязательные и дополнительные поля в " + where);
        }
        for (String field : fields) {
            if (!node.has(field)) {
                throw invalid("Отсутствует поле " + where + "." + field);
            }
        }
    }

    static String shorten(String text, int limit) {
        return text.codePointCount(0, text.length()) > limit
                ? text.substring(0, text.offsetByCodePoints(0, limit))
                : text;
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }
}
