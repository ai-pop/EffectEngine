package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import ru.gardenxas.effectengine.data.expr.Expr;

/**
 * Правило «событие + условия → бросок шанса → наложение эффекта».
 *
 * <p>Шанс задаётся таблицей по классам брони цели (как в ТЗ) либо формулой, если нужна
 * зависимость от урона, зачарований или чего-то ещё. Таблица и формула не исключают друг друга:
 * формула, если она задана, получает значение из таблицы как переменную {@code base_chance}.
 */
public record Trigger(String name, Event event, String weaponClass, String effectId, int stage,
                      Map<String, Double> chanceByArmor, double defaultChance, Expr chanceFormula,
                      Conditions conditions, Filter attacker, Filter target, int cooldownTicks,
                      boolean enabled, int priority) {

    public enum Event {
        /** Удар в ближнем бою. */
        MELEE_HIT,
        /** Попадание снарядом (стрела, трезубец, снежок). */
        PROJECTILE_HIT,
        /** Магический урон, в т.ч. Iron's Spells. */
        SPELL_HIT,
        /** Взрыв. */
        EXPLOSION,
        /** Любой урон — срабатывает дополнительно к конкретному виду. */
        ANY_DAMAGE,
        /** Критический удар (вычисляется до расчёта урона). */
        CRITICAL_HIT,
        /** Урон, заблокированный щитом. */
        SHIELD_BLOCK,
        /** Падение с высоты. */
        FALL,
        /** Урон от огня/лавы/огненного дыхания. */
        FIRE,
        /** Утопление или удушье. */
        DROWN,
        /** Голод. */
        STARVE,
        /** Носитель убил другое существо. */
        KILL,
        /** Носитель умер (до применения keepInventory). */
        DEATH,
        /** Здоровье цели упало ниже порога {@code healthBelow}. */
        LOW_HEALTH,
        /** Цель начала блокировать щитом. */
        BLOCK_START,
        /** Цель съела/выпила предмет. */
        CONSUME_ITEM,
        /** Цель совершила рывок спринтом (в т.ч. combatroll). */
        SPRINT_START,
        /** Периодическая проверка раз в {@code pollTicks} тиков — «аура», окружение. */
        TICK
    }

    /**
     * Дополнительные условия срабатывания.
     *
     * @param requireEffect        эффект, который уже должен висеть на цели (каскад «глубокая рана»)
     * @param requireEffectStage   минимальная стадия этого эффекта; -1 — любая
     * @param requireStageName     имя стадии вместо номера; разрешается в индекс при загрузке
     * @param forbidEffect         эффект, при наличии которого триггер молчит
     */
    public record Conditions(double minDamage, double maxDamage, boolean requireDirectHit,
                             boolean requireCritical, String requireEffect, int requireEffectStage,
                             String requireStageName, String forbidEffect,
                             List<String> excludeDamageTypes, boolean requireTargetAlive,
                             double targetHealthBelow, double targetHealthAbove,
                             double attackerHealthBelow, boolean requireTargetOnGround,
                             boolean requireTargetSprinting, boolean requireAttackerSprinting,
                             boolean requireTargetInWater, boolean requireTargetOnFire,
                             boolean requireBackstab, List<String> requireDamageTypes,
                             List<String> attackerHeldItems, List<String> dimensions,
                             int pollTicks) {

        /** Копия с разрешённым индексом стадии — вызывается загрузчиком. */
        public Conditions withStage(int index) {
            return new Conditions(minDamage, maxDamage, requireDirectHit, requireCritical, requireEffect,
                    index, "", forbidEffect, excludeDamageTypes, requireTargetAlive,
                    targetHealthBelow, targetHealthAbove, attackerHealthBelow, requireTargetOnGround,
                    requireTargetSprinting, requireAttackerSprinting, requireTargetInWater,
                    requireTargetOnFire, requireBackstab, requireDamageTypes, attackerHeldItems,
                    dimensions, pollTicks);
        }
    }

    /** Кого учитывать: игроки, мобы, NPC. */
    public record Filter(boolean players, boolean mobs, boolean npcs) {
        public static Filter all() {
            return new Filter(true, true, true);
        }
    }

    public static Trigger parse(JsonObject o, int index, ValidationReport report) {
        String name = Json.string(o, "name", "trigger_" + index);
        String path = "triggers.json[" + name + "]";

        Event event;
        String rawEvent = Json.string(o, "on", "melee_hit");
        try {
            event = Event.valueOf(rawEvent.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException e) {
            report.warn(path + ": unknown event \"" + rawEvent + "\", using melee_hit");
            event = Event.MELEE_HIT;
        }

        String effectId = Json.qualify(Json.string(o, "applies", ""), "effectengine");
        if (effectId.isEmpty()) {
            report.error(path + ": \"applies\" is required");
            return null;
        }

        Map<String, Double> chances = new LinkedHashMap<>();
        JsonObject byArmor = Json.child(o, "chanceByArmor");
        for (var e : byArmor.entrySet()) {
            try {
                double v = e.getValue().getAsDouble();
                if (v < 0 || v > 1) {
                    report.warn(path + ": chance for \"" + e.getKey() + "\" is " + v
                            + ", expected 0..1 (0.35 = 35%)");
                }
                chances.put(e.getKey().toLowerCase(Locale.ROOT), Math.max(0, Math.min(1, v)));
            } catch (RuntimeException ex) {
                report.warn(path + ": chance for \"" + e.getKey() + "\" is not a number, skipped");
            }
        }
        double defaultChance = Json.number(o, "chance", chances.isEmpty() ? 0 : 0);
        if (chances.isEmpty() && !Json.has(o, "chance") && !Json.has(o, "chanceFormula")) {
            report.warn(path + ": no chance declared, the trigger will never fire");
        }

        Expr formula = Json.has(o, "chanceFormula")
                ? Json.expr(o, "chanceFormula", 0, path + ".chanceFormula", report) : null;

        JsonObject c = Json.child(o, "conditions");
        Conditions conditions = new Conditions(
                Json.number(c, "minDamage", 0.0),
                Json.number(c, "maxDamage", Double.MAX_VALUE),
                Json.bool(c, "requireDirectHit", true),
                Json.bool(c, "requireCritical", false),
                Json.qualify(Json.string(c, "targetHasEffect", ""), "effectengine"),
                stageIndex(c),
                stageName(c),
                Json.qualify(Json.string(c, "targetLacksEffect", ""), "effectengine"),
                Json.strings(c, "excludeDamageTypes"),
                Json.bool(c, "requireTargetAlive", true),
                Json.number(c, "targetHealthBelow", Double.MAX_VALUE),
                Json.number(c, "targetHealthAbove", -1.0),
                Json.number(c, "attackerHealthBelow", Double.MAX_VALUE),
                Json.bool(c, "requireTargetOnGround", false),
                Json.bool(c, "requireTargetSprinting", false),
                Json.bool(c, "requireAttackerSprinting", false),
                Json.bool(c, "requireTargetInWater", false),
                Json.bool(c, "requireTargetOnFire", false),
                Json.bool(c, "requireBackstab", false),
                Json.strings(c, "requireDamageTypes"),
                Json.strings(c, "attackerHeldItems"),
                Json.strings(c, "dimensions"),
                Json.ticks(c, "pollTicks", "poll", 20, path, report));

        return new Trigger(name, event,
                Json.string(o, "weaponClass", "").toLowerCase(Locale.ROOT),
                effectId,
                Json.integer(o, "stage", 0),
                Map.copyOf(chances), defaultChance, formula, conditions,
                filter(Json.child(o, "attackerFilter")), filter(Json.child(o, "targetFilter")),
                Json.ticks(o, "cooldownTicks", "cooldown", 0, path, report),
                Json.bool(o, "enabled", true),
                Json.integer(o, "priority", 0));
    }

    /**
     * {@code targetEffectStage} принимает и номер ({@code 2}), и имя ({@code "heavy"}).
     * Имя нельзя разрешить здесь — объявление эффекта ещё не прочитано, поэтому оно
     * сохраняется строкой, а {@link Loader} подставляет индекс, когда весь пак загружен.
     */
    private static int stageIndex(JsonObject c) {
        if (!Json.has(c, "targetEffectStage")) {
            return -1;
        }
        try {
            return c.get(Json.key(c, "targetEffectStage")).getAsInt();
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static String stageName(JsonObject c) {
        if (!Json.has(c, "targetEffectStage")) {
            return "";
        }
        try {
            c.get(Json.key(c, "targetEffectStage")).getAsInt();
            return "";
        } catch (RuntimeException e) {
            return Json.string(c, "targetEffectStage", "");
        }
    }

    /** Копия триггера с разрешённым индексом стадии. */
    public Trigger withConditions(Conditions c) {
        return new Trigger(name, event, weaponClass, effectId, stage, chanceByArmor, defaultChance,
                chanceFormula, c, attacker, target, cooldownTicks, enabled, priority);
    }

    private static Filter filter(JsonObject o) {
        if (o.size() == 0) {
            return Filter.all();
        }
        return new Filter(Json.bool(o, "players", true), Json.bool(o, "mobs", true),
                Json.bool(o, "npcs", true));
    }

    /** Базовый шанс для класса брони цели. */
    public double chanceFor(String armorClass) {
        Double v = chanceByArmor.get(armorClass);
        return v == null ? defaultChance : v;
    }
}
