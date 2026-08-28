package ru.gardenxas.effectengine.data;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import ru.gardenxas.effectengine.data.expr.Expr;
import ru.gardenxas.effectengine.data.expr.ExprException;

/**
 * Мягкое чтение JSON. Любое поле имеет значение по умолчанию, а ошибка типа превращается в
 * предупреждение, а не в исключение: один кривой файл не должен ронять весь пак.
 */
public final class Json {

    public static final Gson GSON = new Gson();

    private Json() {
    }

    public static JsonObject object(Path file) throws IOException {
        try (Reader r = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            JsonElement e = JsonParser.parseReader(r);
            if (!e.isJsonObject()) {
                throw new IOException(file.getFileName() + ": root must be a JSON object");
            }
            return e.getAsJsonObject();
        }
    }


    /**
     * Ищет ключ, принимая и {@code snake_case}, и {@code camelCase}.
     *
     * <p>Файлы пишут админы, а не программа. Требовать от них ровно одного стиля — значит
     * ловить в поддержке «эффект не работает» из-за {@code duration_seconds} вместо
     * {@code durationSeconds}. Дешевле принять оба написания здесь, один раз.
     *
     * @return фактически присутствующий ключ либо {@code key}, если ни одного варианта нет
     */
    public static String key(JsonObject o, String key) {
        if (o.has(key)) {
            return key;
        }
        String snake = toSnake(key);
        if (!snake.equals(key) && o.has(snake)) {
            return snake;
        }
        String camel = toCamel(key);
        if (!camel.equals(key) && o.has(camel)) {
            return camel;
        }
        return key;
    }

    private static String toSnake(String key) {
        StringBuilder sb = new StringBuilder(key.length() + 4);
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (Character.isUpperCase(c)) {
                sb.append('_').append(Character.toLowerCase(c));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static String toCamel(String key) {
        if (key.indexOf('_') < 0) {
            return key;
        }
        StringBuilder sb = new StringBuilder(key.length());
        boolean upper = false;
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            if (c == '_') {
                upper = true;
            } else {
                sb.append(upper ? Character.toUpperCase(c) : c);
                upper = false;
            }
        }
        return sb.toString();
    }

    public static boolean has(JsonObject o, String k) {
        return o.has(key(o, k));
    }

    public static String string(JsonObject o, String rawKey, String def) {
        String key = key(o, rawKey);
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    public static boolean bool(JsonObject o, String rawKey, boolean def) {
        String key = key(o, rawKey);
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsBoolean() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    public static int integer(JsonObject o, String rawKey, int def) {
        String key = key(o, rawKey);
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsInt() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    public static double number(JsonObject o, String rawKey, double def) {
        String key = key(o, rawKey);
        try {
            return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsDouble() : def;
        } catch (RuntimeException e) {
            return def;
        }
    }

    /**
     * Длительность в тиках. Дополнительно принимает поле-синоним в секундах
     * ({@code durationSeconds}, {@code intervalSeconds}) — админам так удобнее, чем считать тики.
     */
    public static int ticks(JsonObject o, String tickKey, String base, int def, String path,
                            ValidationReport report) {
        if (has(o, tickKey)) {
            return integer(o, tickKey, def);
        }
        String secKey = base + "Seconds";
        if (has(o, secKey)) {
            double seconds = number(o, secKey, def / 20.0);
            return (int) Math.round(seconds * 20.0);
        }
        return def;
    }

    public static List<String> strings(JsonObject o, String rawKey) {
        String key = key(o, rawKey);
        List<String> out = new ArrayList<>();
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return List.copyOf(out);
        }
        JsonElement e = o.get(key);
        if (e.isJsonArray()) {
            for (JsonElement x : e.getAsJsonArray()) {
                if (!x.isJsonNull()) {
                    out.add(x.getAsString());
                }
            }
        } else {
            out.add(e.getAsString());
        }
        return List.copyOf(out);
    }

    public static JsonArray array(JsonObject o, String rawKey) {
        String key = key(o, rawKey);
        return o.has(key) && o.get(key).isJsonArray() ? o.getAsJsonArray(key) : new JsonArray();
    }

    public static JsonObject child(JsonObject o, String rawKey) {
        String key = key(o, rawKey);
        return o.has(key) && o.get(key).isJsonObject() ? o.getAsJsonObject(key) : new JsonObject();
    }

    /** Формула: число, инфиксная строка или дерево. Ошибка разбора → предупреждение + константа. */
    public static Expr expr(JsonObject o, String rawKey, double def, String path, ValidationReport report) {
        String key = key(o, rawKey);
        if (!o.has(key) || o.get(key).isJsonNull()) {
            return Expr.number(def);
        }
        try {
            return Expr.parse(o.get(key), path);
        } catch (ExprException e) {
            if (report != null) {
                report.warn(path + ": " + e.reason() + ", using " + def);
            }
            return Expr.number(def);
        } catch (RuntimeException e) {
            if (report != null) {
                report.warn(path + ": invalid formula, using " + def);
            }
            return Expr.number(def);
        }
    }

    /** Цвет "#RRGGBB" / "#AARRGGBB" / голый hex. Непарсимое значение → {@code def}. */
    public static int color(String raw, int def) {
        if (raw == null) {
            return def;
        }
        String v = raw.trim();
        if (v.startsWith("#")) {
            v = v.substring(1);
        }
        try {
            long parsed = Long.parseLong(v, 16);
            return v.length() <= 6 ? (int) (0xFF000000L | parsed) : (int) parsed;
        } catch (NumberFormatException e) {
            return def;
        }
    }

    /** Приводит "bleeding" к "effectengine:bleeding". */
    public static String qualify(String id, String namespace) {
        String v = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        return v.isEmpty() || v.contains(":") ? v : namespace + ":" + v;
    }
}
