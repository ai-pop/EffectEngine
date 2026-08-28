package ru.gardenxas.effectengine.service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.data.Trigger;
import ru.gardenxas.effectengine.data.expr.EvalContext;
import ru.gardenxas.effectengine.effect.ModEffects;

/** Проверяет триггеры на попадании и накладывает то, что выпало по броску. */
public final class TriggerEngine {

    private final EffectApplier applier;
    private final ImmunityTracker immunity;
    private final Map<UUID, Map<String, Long>> cooldowns = new HashMap<>();
    /** Последний разбор попадания — показывает {@code /effectengine explain}. */
    private final Map<UUID, List<String>> lastExplain = new HashMap<>();

    public TriggerEngine(EffectApplier applier, ImmunityTracker immunity) {
        this.applier = applier;
        this.immunity = immunity;
    }

    /**
     * Обрабатывает состоявшееся попадание.
     *
     * @param amount фактически нанесённый урон, уже после брони и резистов
     */
    public void onHit(LivingEntity target, DamageSource source, float amount, RuntimeData data,
                      Trigger.Event event, boolean explain) {
        if (!data.settings().enabled() || data.triggers().isEmpty()) {
            return;
        }
        Entity attacker = source.getEntity();
        LivingEntity livingAttacker = attacker instanceof LivingEntity le ? le : null;

        if (data.settings().pvpOnly() && !(target instanceof Player && attacker instanceof Player)) {
            return;
        }
        if (!data.settings().affectMobs() && !(target instanceof Player)) {
            return;
        }

        // Урон от собственных эффектов не должен провоцировать новые броски:
        // иначе тик кровотечения ролит ещё одно кровотечение и получается лавина.
        String damageTypeId = damageType(source);
        if (damageTypeId.startsWith(EffectEngine.ID + ":")) {
            return;
        }

        Classifier.ArmorResult armor = Classifier.armor(target, data);
        String weaponClass = weaponClass(source, livingAttacker, data, event);
        List<String> log = explain ? new ArrayList<>() : null;

        for (Trigger t : data.triggers()) {
            if (!t.enabled() || t.event() != event) {
                continue;
            }
            String verdict = evaluate(t, target, livingAttacker, source, amount, data, armor,
                    weaponClass, damageTypeId);
            if (log != null) {
                log.add(t.name() + ": " + verdict);
            }
        }
        if (log != null) {
            lastExplain.put(target.getUUID(), List.copyOf(log));
        }
    }

    /** Возвращает человекочитаемый вердикт по одному триггеру. */
    private String evaluate(Trigger t, LivingEntity target, LivingEntity attacker, DamageSource source,
                            float amount, RuntimeData data, Classifier.ArmorResult armor,
                            String weaponClass, String damageTypeId) {
        if (!t.weaponClass().isEmpty() && !t.weaponClass().equals(weaponClass)) {
            return "не подходит класс оружия (" + (weaponClass.isEmpty() ? "неизвестно" : weaponClass) + ")";
        }
        Trigger.Conditions c = t.conditions();
        if (amount < c.minDamage()) {
            return "урон " + fmt(amount) + " < minDamage " + fmt(c.minDamage());
        }
        if (amount > c.maxDamage()) {
            return "урон " + fmt(amount) + " > maxDamage " + fmt(c.maxDamage());
        }
        for (String excluded : c.excludeDamageTypes()) {
            if (damageTypeId.equals(excluded)) {
                return "тип урона " + damageTypeId + " исключён";
            }
        }
        if (c.requireTargetAlive() && !target.isAlive()) {
            return "цель мертва";
        }
        if (c.requireDirectHit() && source.getDirectEntity() == null) {
            return "не прямое попадание";
        }
        if (!matchesFilter(attacker, t.attacker())) {
            return "атакующий отфильтрован";
        }
        if (!matchesFilter(target, t.target())) {
            return "цель отфильтрована";
        }
        if (!c.requireEffect().isEmpty() && !hasEffect(target, c.requireEffect(), c.requireEffectStage())) {
            return "нет требуемого эффекта " + c.requireEffect()
                    + (c.requireEffectStage() >= 0 ? " стадии " + c.requireEffectStage() : "");
        }
        if (!c.forbidEffect().isEmpty() && hasEffect(target, c.forbidEffect(), -1)) {
            return "запрещающий эффект " + c.forbidEffect() + " активен";
        }
        if (onCooldown(target, t)) {
            return "кулдаун триггера";
        }
        String extra = checkExtended(c, target, attacker, source, damageTypeId);
        if (extra != null) {
            return extra;
        }

        double chance = chance(t, data, armor, amount, target, attacker);
        if (chance <= 0) {
            return "шанс 0";
        }
        boolean roll = target.getRandom().nextDouble() < chance;
        String prefix = "шанс " + pct(chance) + " -> " + (roll ? "выпал" : "не выпал");
        if (!roll) {
            return prefix;
        }

        EffectDef def = data.effect(idOf(t.effectId()));
        if (def == null) {
            return prefix + ", но эффект не объявлен";
        }
        EffectApplier.Result result = applier.apply(target, def, t.stage());
        if (result.success()) {
            markCooldown(target, t);
            // on_enter НЕ вызывается здесь: его выполняет BehaviorRunner в момент, когда видит
            // новую стадию. Иначе эффект, выданный ванильной /effect или каскадом apply_effect,
            // молча терял бы весь свой on_enter.
        }
        if (data.settings().debugLog()) {
            EffectEngine.LOG.info("[trigger] {} -> {} on {}: {}", t.name(), def.id(),
                    target.getName().getString(), result.description());
        }
        return prefix + ", " + result.description();
    }

    /**
     * Расширенные условия: состояние цели и атакующего, тип урона, предмет в руке, измерение.
     * Возвращает причину отказа или {@code null}, если всё сошлось.
     */
    private String checkExtended(Trigger.Conditions c, LivingEntity target, LivingEntity attacker,
                                 DamageSource source, String damageTypeId) {
        if (target.getHealth() >= c.targetHealthBelow()) {
            return "здоровье цели " + fmt(target.getHealth()) + " >= targetHealthBelow "
                    + fmt(c.targetHealthBelow());
        }
        if (target.getHealth() <= c.targetHealthAbove()) {
            return "здоровье цели " + fmt(target.getHealth()) + " <= targetHealthAbove "
                    + fmt(c.targetHealthAbove());
        }
        if (attacker != null && attacker.getHealth() >= c.attackerHealthBelow()) {
            return "здоровье атакующего >= attackerHealthBelow";
        }
        if (c.requireTargetOnGround() && !target.onGround()) {
            return "цель в воздухе";
        }
        if (c.requireTargetSprinting() && !target.isSprinting()) {
            return "цель не спринтует";
        }
        if (c.requireAttackerSprinting() && (attacker == null || !attacker.isSprinting())) {
            return "атакующий не спринтует";
        }
        if (c.requireTargetInWater() && !target.isInWater()) {
            return "цель не в воде";
        }
        if (c.requireTargetOnFire() && !target.isOnFire()) {
            return "цель не горит";
        }
        if (c.requireBackstab() && !isBackstab(target, attacker)) {
            return "удар не в спину";
        }
        if (!c.requireDamageTypes().isEmpty() && !c.requireDamageTypes().contains(damageTypeId)) {
            return "тип урона " + damageTypeId + " не в списке requireDamageTypes";
        }
        if (!c.attackerHeldItems().isEmpty()) {
            if (attacker == null) {
                return "нет атакующего для проверки предмета";
            }
            String held = net.minecraftforge.registries.ForgeRegistries.ITEMS
                    .getKey(attacker.getMainHandItem().getItem()).toString();
            // Шаблон с префиксом "!" — отрицание: предмет, под него попавший, отсекает
            // триггер. Так список «все версии полуторного меча» не приходится переписывать,
            // чтобы выкинуть из него ржавый.
            boolean hasPositive = false;
            boolean matched = false;
            for (String pattern : c.attackerHeldItems()) {
                if (pattern.startsWith("!")) {
                    if (globMatches(held, pattern.substring(1))) {
                        return "предмет в руке " + held + " исключён шаблоном " + pattern;
                    }
                } else {
                    hasPositive = true;
                    if (globMatches(held, pattern)) {
                        matched = true;
                    }
                }
            }
            if (hasPositive && !matched) {
                return "предмет в руке " + held + " не подходит";
            }
        }
        if (!c.dimensions().isEmpty()) {
            String dim = target.level().dimension().location().toString();
            if (!c.dimensions().contains(dim)) {
                return "измерение " + dim + " не в списке";
            }
        }
        return null;
    }

    /** Тот же glob-синтаксис, что в matcher'ах классов оружия: {@code *} — любая подстрока. */
    private static boolean globMatches(String id, String pattern) {
        String p = pattern.toLowerCase(java.util.Locale.ROOT);
        String v = id.toLowerCase(java.util.Locale.ROOT);
        if (p.indexOf('*') < 0) {
            return v.equals(p);
        }
        StringBuilder sb = new StringBuilder("^");
        for (int i = 0; i < p.length(); i++) {
            char ch = p.charAt(i);
            sb.append(ch == '*' ? ".*" : java.util.regex.Pattern.quote(String.valueOf(ch)));
        }
        return v.matches(sb.append('$').toString());
    }

    /**
     * Удар в спину: атакующий смотрит примерно в ту же сторону, куда повёрнута цель.
     * Порог 90 градусов по горизонтали — задняя полусфера.
     */
    private static boolean isBackstab(LivingEntity target, LivingEntity attacker) {
        if (attacker == null) {
            return false;
        }
        net.minecraft.world.phys.Vec3 targetLook = target.getLookAngle().normalize();
        net.minecraft.world.phys.Vec3 toAttacker = attacker.position()
                .subtract(target.position()).normalize();
        return targetLook.dot(toAttacker) < 0;
    }

    private double chance(Trigger t, RuntimeData data, Classifier.ArmorResult armor, float amount,
                          LivingEntity target, LivingEntity attacker) {
        double base;
        if (data.armor().mixedPolicy() == ru.gardenxas.effectengine.data.ArmorClasses.MixedPolicy.AVERAGE_CHANCE) {
            base = Classifier.averageChance(armor, data, t::chanceFor);
        } else {
            base = t.chanceFor(armor.armorClass());
        }
        if (t.chanceFormula() == null) {
            return clamp01(base);
        }
        EvalContext ctx = new EvalContext()
                .put("base_chance", base)
                .put("damage", amount)
                .put("target_health", target.getHealth())
                .put("target_max_health", target.getMaxHealth())
                .put("target_armor", target.getArmorValue())
                .put("attacker_health", attacker == null ? 0 : attacker.getHealth());
        return clamp01(t.chanceFormula().eval(ctx));
    }

    private String weaponClass(DamageSource source, LivingEntity attacker, RuntimeData data,
                               Trigger.Event event) {
        Entity direct = source.getDirectEntity();
        if (event == Trigger.Event.PROJECTILE_HIT && direct instanceof Projectile projectile) {
            String entityId = String.valueOf(
                    net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(projectile.getType()));
            ItemStack stack = attacker == null ? ItemStack.EMPTY : attacker.getMainHandItem();
            return Classifier.projectile(entityId, stack, data);
        }
        if (attacker == null) {
            return "";
        }
        return Classifier.weapon(attacker.getMainHandItem(), data);
    }

    private static boolean matchesFilter(LivingEntity entity, Trigger.Filter filter) {
        if (entity == null) {
            return true;
        }
        if (entity instanceof Player) {
            return filter.players();
        }
        // NPC из IwCNPC и подобных модов определяются по namespace типа сущности.
        String type = String.valueOf(
                net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
        boolean npc = type.contains("npc");
        return npc ? filter.npcs() : filter.mobs();
    }

    private static boolean hasEffect(LivingEntity target, String id, int minStage) {
        MobEffect effect = ModEffects.get(idOf(id));
        if (effect == null) {
            return false;
        }
        MobEffectInstance active = target.getEffect(effect);
        return active != null && (minStage < 0 || active.getAmplifier() >= minStage);
    }

    private boolean onCooldown(LivingEntity target, Trigger t) {
        if (t.cooldownTicks() <= 0) {
            return false;
        }
        Map<String, Long> map = cooldowns.get(target.getUUID());
        if (map == null) {
            return false;
        }
        Long until = map.get(t.name());
        return until != null && until > immunity.now();
    }

    private void markCooldown(LivingEntity target, Trigger t) {
        if (t.cooldownTicks() <= 0) {
            return;
        }
        cooldowns.computeIfAbsent(target.getUUID(), k -> new HashMap<>())
                .put(t.name(), immunity.now() + t.cooldownTicks());
    }

    public List<String> explain(UUID entity) {
        return lastExplain.getOrDefault(entity, List.of());
    }

    public void forget(UUID entity) {
        cooldowns.remove(entity);
        lastExplain.remove(entity);
    }

    public static String idOf(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }

    private static String damageType(DamageSource source) {
        return source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse("unknown");
    }

    private static double clamp01(double v) {
        return v < 0 ? 0 : (v > 1 ? 1 : v);
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    private static String pct(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f%%", v * 100);
    }
}
