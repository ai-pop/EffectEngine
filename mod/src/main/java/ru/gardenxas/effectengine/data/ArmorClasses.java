package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Категории брони и правило свода смешанного комплекта к одной категории.
 *
 * <p>ТЗ описывает три категории (без брони / лёгкая / тяжёлая), но жёстко их не зашиваем:
 * список классов читается из JSON, поэтому сервер может завести четвёртую категорию,
 * не трогая код.
 */
public record ArmorClasses(String noneClass, Map<String, Integer> slotWeights, MixedPolicy mixedPolicy,
                           Map<String, Matcher> classes, String unlisted, List<String> order) {

    /** Как свести разные категории в разных слотах к одной итоговой. */
    public enum MixedPolicy {
        /**
         * Каждый слот голосует своим весом (нагрудник тяжелее шлема), побеждает наибольшая сумма.
         * Пустой слот голосует за «без брони», поэтому один надетый шлем не делает цель бронированной.
         */
        WEIGHTED_MAJORITY,
        /** Достаточно одного тяжёлого элемента, чтобы цель считалась тяжелобронированной. */
        HIGHEST,
        /** Решает только нагрудник. */
        CHEST_ONLY,
        /** Итоговый шанс = среднее взвешенное по шансам каждого слота. */
        AVERAGE_CHANCE
    }

    public static final List<String> SLOTS = List.of("head", "chest", "legs", "feet");

    public static ArmorClasses parse(JsonObject o, ValidationReport report) {
        String none = Json.string(o, "noneClass", "none").toLowerCase(Locale.ROOT);

        Map<String, Integer> weights = new LinkedHashMap<>();
        JsonObject slots = Json.child(o, "slots");
        weights.put("head", Json.integer(slots, "head", 1));
        weights.put("chest", Json.integer(slots, "chest", 3));
        weights.put("legs", Json.integer(slots, "legs", 2));
        weights.put("feet", Json.integer(slots, "feet", 1));

        MixedPolicy policy;
        String raw = Json.string(o, "mixedPolicy", "weighted_majority");
        try {
            policy = MixedPolicy.valueOf(raw.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            report.warn("armor_classes.json: unknown mixedPolicy \"" + raw + "\", using weighted_majority");
            policy = MixedPolicy.WEIGHTED_MAJORITY;
        }

        Map<String, Matcher> classes = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();
        JsonObject cls = Json.child(o, "classes");
        for (var e : cls.entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            if (name.startsWith("_")) {
                continue;
            }
            if (!e.getValue().isJsonObject()) {
                report.warn("armor_classes.json: class \"" + name + "\" is not an object, skipped");
                continue;
            }
            classes.put(name, Matcher.parse(e.getValue().getAsJsonObject()));
            order.add(name);
        }
        if (classes.isEmpty()) {
            report.warn("armor_classes.json: no armor classes declared, everything counts as \"" + none + "\"");
        }

        String unlisted = Json.string(o, "unlisted", none).toLowerCase(Locale.ROOT);
        if (!unlisted.equals(none) && !classes.containsKey(unlisted)) {
            report.warn("armor_classes.json: unlisted=\"" + unlisted + "\" is not a declared class, using " + none);
            unlisted = none;
        }
        report.stat("armorClasses", classes.size());
        return new ArmorClasses(none, Map.copyOf(weights), policy, Map.copyOf(classes), unlisted,
                List.copyOf(order));
    }

    /** Класс одного предмета брони; {@code null} для пустого слота. */
    public String classify(String itemId, Set<String> tags) {
        if (itemId == null || itemId.isEmpty()) {
            return null;
        }
        String best = null;
        int bestScore = 0;
        for (var e : classes.entrySet()) {
            int score = e.getValue().match(itemId, tags);
            if (score > bestScore) {
                bestScore = score;
                best = e.getKey();
            }
        }
        return best == null ? unlisted : best;
    }

    public boolean isNone(String className) {
        return className == null || className.equals(noneClass);
    }

    /** Слоты в порядке веса, для читаемого вывода в explain. */
    public int slotWeight(String slot) {
        return slotWeights.getOrDefault(slot, 1);
    }
}
