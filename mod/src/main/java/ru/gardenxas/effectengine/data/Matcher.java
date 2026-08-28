package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Сопоставление id предмета с классом (брони или оружия).
 *
 * <p>Три способа объявить принадлежность, в порядке убывания приоритета:
 * <ol>
 *   <li>{@code items} — точный id, побеждает всегда;</li>
 *   <li>{@code patterns} — wildcard {@code *} по всему id ({@code "magistuarmory:*plate*"});</li>
 *   <li>{@code tags} / {@code namespaces} — самое широкое правило.</li>
 * </ol>
 * Такой порядок позволяет описать семейство одним паттерном и тут же выбить из него исключение
 * точным id, не переписывая паттерн. Отдельный список {@code exclude} снимает совпадение
 * независимо от источника — им отсекаются варианты моделей вроде {@code *_blocking}.
 */
public final class Matcher {

    private final Set<String> items;
    private final List<Pattern> patterns;
    private final List<String> rawPatterns;
    private final Set<String> namespaces;
    private final Set<String> tags;
    private final List<Pattern> excludes;
    private final List<String> rawExcludes;

    private Matcher(Set<String> items, List<Pattern> patterns, List<String> rawPatterns, Set<String> namespaces,
                    Set<String> tags, List<Pattern> excludes, List<String> rawExcludes) {
        this.items = items;
        this.patterns = patterns;
        this.rawPatterns = rawPatterns;
        this.namespaces = namespaces;
        this.tags = tags;
        this.excludes = excludes;
        this.rawExcludes = rawExcludes;
    }

    public static Matcher parse(JsonObject o) {
        Set<String> items = new HashSet<>();
        for (String s : Json.strings(o, "items")) {
            items.add(s.trim().toLowerCase(Locale.ROOT));
        }
        List<String> rawPatterns = Json.strings(o, "patterns");
        List<String> rawExcludes = Json.strings(o, "exclude");
        Set<String> namespaces = new HashSet<>();
        for (String s : Json.strings(o, "namespaces")) {
            namespaces.add(s.trim().toLowerCase(Locale.ROOT));
        }
        Set<String> tags = new HashSet<>();
        for (String s : Json.strings(o, "tags")) {
            tags.add(s.trim().toLowerCase(Locale.ROOT));
        }
        return new Matcher(items, compile(rawPatterns), rawPatterns, namespaces, tags,
                compile(rawExcludes), rawExcludes);
    }

    public static Matcher empty() {
        return new Matcher(Set.of(), List.of(), List.of(), Set.of(), Set.of(), List.of(), List.of());
    }

    private static List<Pattern> compile(List<String> globs) {
        List<Pattern> out = new ArrayList<>();
        for (String glob : globs) {
            out.add(Pattern.compile(regex(glob), Pattern.CASE_INSENSITIVE));
        }
        return List.copyOf(out);
    }

    /** Переводит glob в regex, экранируя всё кроме {@code *}. */
    private static String regex(String glob) {
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            if (c == '*') {
                sb.append(".*");
            } else {
                sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return sb.append('$').toString();
    }

    /** Сила совпадения: 3 — точный id, 2 — паттерн, 1 — тег/неймспейс, 0 — нет. 0 при exclude. */
    public int match(String itemId, Set<String> itemTags) {
        String id = itemId.toLowerCase(Locale.ROOT);
        for (Pattern p : excludes) {
            if (p.matcher(id).matches()) {
                return 0;
            }
        }
        if (items.contains(id)) {
            return 3;
        }
        for (Pattern p : patterns) {
            if (p.matcher(id).matches()) {
                return 2;
            }
        }
        if (itemTags != null) {
            for (String t : itemTags) {
                if (tags.contains(t.toLowerCase(Locale.ROOT))) {
                    return 1;
                }
            }
        }
        int colon = id.indexOf(':');
        String ns = colon < 0 ? "minecraft" : id.substring(0, colon);
        return namespaces.contains(ns) ? 1 : 0;
    }

    public boolean isEmpty() {
        return items.isEmpty() && patterns.isEmpty() && namespaces.isEmpty() && tags.isEmpty();
    }

    /** Человекочитаемое описание для {@code /effectengine explain}. */
    public String describe() {
        List<String> parts = new ArrayList<>();
        if (!items.isEmpty()) {
            parts.add(items.size() + " item(s)");
        }
        if (!rawPatterns.isEmpty()) {
            parts.add("patterns " + rawPatterns);
        }
        if (!tags.isEmpty()) {
            parts.add("tags " + tags);
        }
        if (!namespaces.isEmpty()) {
            parts.add("namespaces " + namespaces);
        }
        if (!rawExcludes.isEmpty()) {
            parts.add("except " + rawExcludes);
        }
        return parts.isEmpty() ? "(empty)" : String.join(", ", parts);
    }

    public Set<String> exactItems() {
        return Set.copyOf(items);
    }
}
