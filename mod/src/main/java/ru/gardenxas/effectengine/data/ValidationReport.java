package ru.gardenxas.effectengine.data;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Итог разбора data root, собранный без единого касания активного кэша.
 *
 * <p>Позволяет {@code /effectengine validate} рассказать обо всех проблемах сразу, а не падать
 * на первой: админ правит пак целиком, а не по одной опечатке за перезагрузку.
 */
public final class ValidationReport {

    private final List<String> warnings = new ArrayList<>();
    private final List<String> errors = new ArrayList<>();
    private final List<String> sources = new ArrayList<>();
    private final Map<String, Integer> statistics = new LinkedHashMap<>();
    private int files;
    private int schemaVersion = -1;
    private String dataVersion = "unknown";

    public void warn(String message) {
        warnings.add(message);
    }

    public void error(String message) {
        errors.add(message);
    }

    public void source(String file) {
        sources.add(file);
        files++;
    }

    public void stat(String key, int value) {
        statistics.put(key, value);
    }

    public void schema(int version, String dataVersionValue) {
        schemaVersion = version;
        dataVersion = dataVersionValue;
    }

    public List<String> warnings() {
        return List.copyOf(warnings);
    }

    public List<String> errors() {
        return List.copyOf(errors);
    }

    public List<String> sources() {
        return List.copyOf(sources);
    }

    public Map<String, Integer> statistics() {
        return Map.copyOf(statistics);
    }

    public int files() {
        return files;
    }

    public int schemaVersion() {
        return schemaVersion;
    }

    public String dataVersion() {
        return dataVersion;
    }

    public boolean ok() {
        return errors.isEmpty();
    }

    /** Многострочный отчёт для чата и лога. */
    public String format() {
        StringBuilder sb = new StringBuilder();
        sb.append(ok() ? "valid" : "invalid");
        sb.append(" — ").append(files).append(" file(s), schema ").append(schemaVersion)
                .append(", dataVersion ").append(dataVersion);
        if (!statistics.isEmpty()) {
            sb.append('\n');
            List<String> parts = new ArrayList<>();
            for (var e : statistics.entrySet()) {
                parts.add(e.getKey() + "=" + e.getValue());
            }
            sb.append("  ").append(String.join(", ", parts));
        }
        for (String e : errors) {
            sb.append("\n  ERROR  ").append(e);
        }
        for (String w : warnings) {
            sb.append("\n  warn   ").append(w);
        }
        if (errors.isEmpty() && warnings.isEmpty()) {
            sb.append("\n  no problems found");
        }
        return sb.toString();
    }
}
