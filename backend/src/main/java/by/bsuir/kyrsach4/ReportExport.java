package by.bsuir.kyrsach4;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Arrays;
import java.util.stream.Collectors;

final class ReportExport {
    private ReportExport() {}

    static String csv(String source, JsonNode report) {
        StringBuilder out = new StringBuilder("\ufeff");
        row(out, "Раздел", "Показатель", "Значение");
        row(out, "Источник", "Название", source);
        boolean partial = report.path("sample").path("partial").asBoolean(false);
        row(out, "Выборка", "coverage", partial ? "PARTIAL" : "UNKNOWN");
        row(out, "Ограничение", "Полнота источника",
                partial ? "Неполная выборка" : "Полнота источника неизвестна; partial=false не подтверждает полный охват");
        report.path("sample")
                .properties()
                .forEach(e -> row(out, "Выборка", e.getKey(), value(e.getValue())));
        report.path("overview")
                .path("metrics")
                .properties()
                .forEach(
                        e ->
                                e.getValue()
                                        .properties()
                                        .forEach(
                                                v ->
                                                        row(
                                                                out,
                                                                e.getKey(),
                                                                v.getKey(),
                                                                value(v.getValue()))));
        row(out, "Динамика", "Дата публикации UTC", "Публикации", "Отметки накоплено", "Ответы накоплено", "Репосты накоплено");
        report.path("activity")
                .forEach(
                        v ->
                                row(
                                        out,
                                        "Динамика",
                                        v.path("date").asText(),
                                        value(v.get("count")),
                                        value(v.get("likes")),
                                        value(v.get("replies")),
                                        value(v.get("reposts"))));
        row(out, "Связи", "Признак", "Отклик", "n", "rho", "p", "q", "Значима");
        report.path("correlations")
                .forEach(
                        v ->
                                row(
                                        out,
                                        "Связи",
                                        v.path("feature").asText(),
                                        v.path("metric").asText(),
                                        value(v.get("n")),
                                        value(v.get("rho")),
                                        value(v.get("pValue")),
                                        value(v.get("qValue")),
                                        value(v.get("significant"))));
        report.path("clusters")
                .path("items")
                .forEach(
                        v -> {
                            row(
                                    out,
                                    "Группа",
                                    value(v.get("index")),
                                    value(v.get("size")),
                                    value(v.get("averageLikes")));
                            v.path("terms")
                                    .forEach(
                                            term ->
                                                    row(
                                                            out,
                                                            "Термин",
                                                            value(v.get("index")),
                                                            term.asText()));
                        });
        report.path("warnings").forEach(v -> row(out, "Ограничение", "", v.asText()));
        row(out, "Метод", "Версия", report.path("algorithmVersion").asText());
        return out.toString();
    }

    private static Object value(JsonNode v) {
        if (v == null || v.isNull()) return "Нет данных";
        return v.isNumber() ? v.numberValue() : v.asText();
    }

    private static void row(StringBuilder out, Object... cells) {
        out.append(Arrays.stream(cells).map(ReportExport::cell).collect(Collectors.joining(";")))
                .append("\r\n");
    }

    private static String cell(Object value) {
        String s = String.valueOf(value);
        // All untrusted text is inert in Excel/LibreOffice, including whitespace-prefixed formulas.
        String leading = s.stripLeading();
        boolean formula = !leading.isEmpty() && "=+@-".indexOf(leading.charAt(0)) >= 0;
        if (!(value instanceof Number)
                && (s.startsWith("\t") || s.startsWith("\r") || s.startsWith("\n") || formula))
            s = "'" + s;
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
