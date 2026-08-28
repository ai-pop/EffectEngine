package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Классы оружия («режущее», «дробящее», «колющее», …), включая метательные снаряды.
 *
 * <p>Классы не зашиты в код: сборка может завести «магическое» или «осадное» и повесить на него
 * свой триггер. Снаряды матчатся отдельным списком, потому что при выстреле у нас на руках
 * id сущности стрелы, а не предмета.
 */
public record WeaponClasses(Map<String, Matcher> classes, Map<String, Matcher> projectiles,
                            List<String> order, String unarmed) {

    public static WeaponClasses parse(JsonObject o, ValidationReport report) {
        Map<String, Matcher> classes = new LinkedHashMap<>();
        Map<String, Matcher> projectiles = new LinkedHashMap<>();
        List<String> order = new ArrayList<>();

        for (var e : o.entrySet()) {
            String name = e.getKey().toLowerCase(Locale.ROOT);
            // Ключи на подчёркивании — комментарии администратора, они не классы.
            // Служебные поля сравниваем без разделителей, чтобы принять и unarmedClass, и unarmed_class.
            String flat = name.replace("_", "");
            if (name.startsWith("_") || flat.equals("unarmedclass") || flat.equals("schemaversion")) {
                continue;
            }
            if (!e.getValue().isJsonObject()) {
                report.warn("weapon_classes.json: class \"" + name + "\" is not an object, skipped");
                continue;
            }
            JsonObject c = e.getValue().getAsJsonObject();
            classes.put(name, Matcher.parse(c));
            // "projectiles" внутри класса — отдельный матчер по типам сущностей-снарядов.
            JsonObject proj = new JsonObject();
            if (c.has("projectiles")) {
                proj.add("patterns", c.get("projectiles"));
                projectiles.put(name, Matcher.parse(proj));
            }
            order.add(name);
        }
        report.stat("weaponClasses", classes.size());
        return new WeaponClasses(Map.copyOf(classes), Map.copyOf(projectiles), List.copyOf(order),
                Json.string(o, "unarmedClass", "unarmed"));
    }

    /** Класс предмета в руке. {@code null}, если оружие ни к чему не отнесено. */
    public String classifyItem(String itemId, Set<String> tags) {
        return best(classes, itemId, tags);
    }

    /** Класс по типу сущности-снаряда ({@code minecraft:arrow}). */
    public String classifyProjectile(String entityId, String itemId, Set<String> tags) {
        String byEntity = best(projectiles, entityId, null);
        if (byEntity != null) {
            return byEntity;
        }
        return itemId == null ? null : best(classes, itemId, tags);
    }

    private static String best(Map<String, Matcher> pool, String id, Set<String> tags) {
        if (id == null || id.isEmpty()) {
            return null;
        }
        String best = null;
        int bestScore = 0;
        for (var e : pool.entrySet()) {
            int score = e.getValue().match(id, tags);
            if (score > bestScore) {
                bestScore = score;
                best = e.getKey();
            }
        }
        return best;
    }
}
