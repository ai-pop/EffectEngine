package ru.gardenxas.effectengine.data;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Объявление эффекта, прочитанное из {@code effects/<id>.json}.
 *
 * <p>Один объявленный эффект = один {@code MobEffect} в реестре. Стадии живут внутри него и
 * отображаются на {@code amplifier}, поэтому усиление кровотечения не плодит новые записи
 * в реестре и не ломает рассинхроном подключение клиента.
 */
public record EffectDef(String id, String path, String nameKey, String descriptionKey, String category,
                        int color, String icon, boolean curableByMilk, boolean persistsThroughDeath,
                        boolean showParticles, boolean visibleInInventory, Reapply reapply,
                        Immunity immunity, List<Stage> stages, List<String> tags) {

    /** Политика повторного срабатывания на цели, у которой эффект уже висит. */
    public enum Policy {
        /** Повышает стадию. Таймер обновляется по правилу {@link Reapply#refresh()}. */
        ESCALATE,
        /** Пока висит — новое срабатывание игнорируется полностью. */
        IGNORE,
        /** Обновляет таймер, стадия не меняется. */
        REFRESH,
        /** Независимые параллельные стаки. */
        STACK
    }

    /** Когда обновлять таймер при повторном срабатывании. */
    public enum Refresh {
        /** Только в момент перехода на новую стадию (кровотечение из ТЗ). */
        STAGE_CHANGE,
        /** Каждое успешное срабатывание. */
        ALWAYS,
        /** Никогда. */
        NEVER
    }

    public record Reapply(Policy policy, Refresh refresh, int maxStacks) {
    }

    /**
     * Иммунитет после спадания эффекта.
     *
     * @param sharedGroup необязательная общая группа: эффекты одной группы делят иммунитет,
     *                    что не даёт зациклить контроль (оглушение → пригвождение → оглушение)
     */
    public record Immunity(int afterExpireTicks, int afterRemovalTicks, String sharedGroup) {
    }

    /**
     * Стадия эффекта. Индекс стадии = amplifier у {@code MobEffectInstance}.
     *
     * @param icon необязательная своя иконка стадии. Пустая строка = брать иконку эффекта;
     *             клиент при этом сперва пробует найти {@code <id>_<номер стадии>.png}.
     */
    public record Stage(String name, int durationTicks, String icon, List<Behavior> behaviors,
                        List<Behavior> onEnter, List<Behavior> onExpire) {
    }

    public int maxStage() {
        return stages.size() - 1;
    }

    public Stage stage(int index) {
        if (stages.isEmpty()) {
            return null;
        }
        return stages.get(Math.max(0, Math.min(index, stages.size() - 1)));
    }

    /** Читает один файл эффекта. Возвращает {@code null}, если объявление непригодно. */
    public static EffectDef parse(JsonObject o, String fileName, ValidationReport report) {
        // fileName может содержать папку пака ("combat/bleeding.json"): для id по умолчанию
        // берём только само имя файла, иначе id уехал бы в "combat/bleeding" и не прошёл
        // проверку символов.
        String bare = fileName.substring(fileName.lastIndexOf('/') + 1).replace(".json", "");
        String rawId = Json.string(o, "id", bare);
        String id = rawId.trim().toLowerCase(Locale.ROOT);
        if (id.isEmpty() || !id.matches("[a-z0-9_]+")) {
            report.error(fileName + ": id \"" + rawId
                    + "\" must match [a-z0-9_]+ (registry names allow nothing else)");
            return null;
        }
        String path = fileName;

        List<Stage> stages = new ArrayList<>();
        var arr = Json.array(o, "stages");
        if (arr.size() == 0) {
            report.error(path + ": at least one stage is required");
            return null;
        }
        for (int i = 0; i < arr.size(); i++) {
            JsonElement e = arr.get(i);
            if (!e.isJsonObject()) {
                report.warn(path + ": stage #" + i + " is not an object, skipped");
                continue;
            }
            JsonObject s = e.getAsJsonObject();
            String sPath = path + ".stages[" + i + "]";
            int duration = Json.ticks(s, "durationTicks", "duration", 200, sPath, report);
            if (duration <= 0) {
                report.warn(sPath + ": duration must be > 0, using 200");
                duration = 200;
            }
            stages.add(new Stage(
                    Json.string(s, "name", "stage_" + i),
                    duration,
                    Json.string(s, "icon", ""),
                    behaviors(s, "behaviors", sPath, report),
                    behaviors(s, "onEnter", sPath, report),
                    behaviors(s, "onExpire", sPath, report)));
        }
        if (stages.isEmpty()) {
            report.error(path + ": no valid stages");
            return null;
        }

        JsonObject re = Json.child(o, "reapply");
        Policy policy = enumOf(Policy.class, Json.string(re, "policy", "ignore"), Policy.IGNORE,
                path + ".reapply.policy", report);
        Refresh refresh = enumOf(Refresh.class, Json.string(re, "refreshTimerOn", "stage_change"),
                Refresh.STAGE_CHANGE, path + ".reapply.refreshTimerOn", report);
        int maxStacks = Math.max(1, Json.integer(re, "maxStacks", 1));

        JsonObject im = Json.child(o, "immunity");
        int afterExpire = Json.ticks(im, "afterExpireTicks", "afterExpire", 0, path + ".immunity", report);
        Immunity immunity = new Immunity(afterExpire,
                Json.ticks(im, "afterRemovalTicks", "afterRemoval", afterExpire, path + ".immunity", report),
                Json.string(im, "sharedGroup", ""));

        String category = Json.string(o, "category", "harmful").toLowerCase(Locale.ROOT);
        if (!List.of("harmful", "beneficial", "neutral").contains(category)) {
            report.warn(path + ": unknown category \"" + category + "\", using harmful");
            category = "harmful";
        }

        return new EffectDef(id, path,
                Json.string(o, "displayNameKey", "effect.effectengine." + id),
                Json.string(o, "descriptionKey", "effect.effectengine." + id + ".desc"),
                category,
                Json.color(Json.string(o, "color", "#FFFFFF"), 0xFFFFFFFF),
                Json.string(o, "icon", "effectengine:textures/mob_effect/" + id + ".png"),
                Json.bool(o, "curableByMilk", true),
                Json.bool(o, "persistsThroughDeath", false),
                Json.bool(o, "showParticles", false),
                Json.bool(o, "visibleInInventory", true),
                new Reapply(policy, refresh, maxStacks), immunity, List.copyOf(stages),
                Json.strings(o, "tags"));
    }

    private static List<Behavior> behaviors(JsonObject o, String key, String path, ValidationReport report) {
        List<Behavior> out = new ArrayList<>();
        var arr = Json.array(o, key);
        for (int i = 0; i < arr.size(); i++) {
            if (!arr.get(i).isJsonObject()) {
                report.warn(path + "." + key + "[" + i + "]: not an object, skipped");
                continue;
            }
            Behavior b = Behavior.parse(arr.get(i).getAsJsonObject(), path + "." + key + "[" + i + "]", report);
            if (b != null) {
                out.add(b);
            }
        }
        return List.copyOf(out);
    }

    private static <E extends Enum<E>> E enumOf(Class<E> type, String raw, E def, String path,
                                                ValidationReport report) {
        try {
            return Enum.valueOf(type, raw.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            report.warn(path + ": unknown value \"" + raw + "\", using " + def.name().toLowerCase(Locale.ROOT));
            return def;
        }
    }
}
