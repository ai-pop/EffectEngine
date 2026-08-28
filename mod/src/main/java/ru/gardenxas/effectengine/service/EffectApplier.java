package ru.gardenxas.effectengine.service;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.LivingEntity;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.effect.ModEffects;

/**
 * Наложение эффекта с учётом политики повторного срабатывания.
 *
 * <p>Здесь живёт самая тонкая часть ТЗ: кровотечение усиливается стадиями, и таймер
 * обновляется <em>только</em> в момент перехода на новую стадию. Попадание по цели, у которой
 * уже третья стадия, не продлевает ничего — иначе кровотечение можно было бы поддерживать
 * бесконечно. Остальные три эффекта не обновляются вовсе.
 */
public final class EffectApplier {

    /** Что произошло при попытке наложить эффект — для логов и {@code /effectengine explain}. */
    public enum Result {
        APPLIED("наложен"),
        ESCALATED("стадия повышена"),
        REFRESHED("таймер обновлён"),
        IGNORED_ACTIVE("уже висит, политика ignore"),
        IGNORED_MAX_STAGE("максимальная стадия"),
        BLOCKED_IMMUNE("иммунитет"),
        BLOCKED_UNREGISTERED("эффект не зарегистрирован");

        private final String description;

        Result(String description) {
            this.description = description;
        }

        public String description() {
            return description;
        }

        public boolean success() {
            return this == APPLIED || this == ESCALATED || this == REFRESHED;
        }
    }

    private final ImmunityTracker immunity;

    public EffectApplier(ImmunityTracker immunity) {
        this.immunity = immunity;
    }

    /**
     * Пытается наложить эффект на цель.
     *
     * @param stage запрашиваемая стадия; для {@code escalate} служит нижней границей
     */
    public Result apply(LivingEntity target, EffectDef def, int stage) {
        MobEffect effect = ModEffects.get(def.id());
        if (effect == null) {
            return Result.BLOCKED_UNREGISTERED;
        }

        String group = immunityGroup(def);
        if (immunity.immune(target.getUUID(), group)) {
            return Result.BLOCKED_IMMUNE;
        }

        MobEffectInstance active = target.getEffect(effect);
        if (active == null) {
            int index = clamp(def, stage);
            target.addEffect(instance(effect, def, index));
            return Result.APPLIED;
        }

        return switch (def.reapply().policy()) {
            case IGNORE -> Result.IGNORED_ACTIVE;
            case REFRESH -> {
                int index = active.getAmplifier();
                target.addEffect(instance(effect, def, index));
                yield Result.REFRESHED;
            }
            case STACK -> {
                // Вертикальный стак: ванильный MobEffectInstance один на сущность, поэтому
                // «стаки» выражаются стадиями, но без потолка политики escalate.
                int index = Math.min(active.getAmplifier() + 1, def.reapply().maxStacks() - 1);
                target.addEffect(instance(effect, def, clamp(def, index)));
                yield Result.ESCALATED;
            }
            case ESCALATE -> escalate(target, effect, def, active);
        };
    }

    /**
     * Кровотечение из ТЗ: повышаем стадию и сбрасываем таймер, но только при переходе.
     * На максимуме — полный отказ, ничего не обновляется.
     */
    private Result escalate(LivingEntity target, MobEffect effect, EffectDef def, MobEffectInstance active) {
        int current = active.getAmplifier();
        if (current >= def.maxStage()) {
            return Result.IGNORED_MAX_STAGE;
        }
        int next = current + 1;
        int duration = switch (def.reapply().refresh()) {
            case STAGE_CHANGE, ALWAYS -> def.stage(next).durationTicks();
            // NEVER: стадия растёт, но остаток времени переносится как есть.
            case NEVER -> Math.max(1, active.getDuration());
        };
        target.addEffect(withCure(new MobEffectInstance(effect, duration, next, false,
                def.showParticles(), def.visibleInInventory()), def));
        return Result.ESCALATED;
    }

    private static MobEffectInstance instance(MobEffect effect, EffectDef def, int stage) {
        return withCure(new MobEffectInstance(effect, def.stage(stage).durationTicks(), stage, false,
                def.showParticles(), def.visibleInInventory()), def);
    }

    /**
     * Молоко. Forge хранит список «лечащих предметов» прямо на инстансе, и по умолчанию там
     * ведро молока. Для эффектов с {@code "curable_by_milk": false} список очищается — это
     * честнее, чем отменять снятие постфактум: ведро тогда просто не считает эффект своим.
     */
    private static MobEffectInstance withCure(MobEffectInstance instance, EffectDef def) {
        if (!def.curableByMilk()) {
            instance.setCurativeItems(java.util.List.of());
        }
        return instance;
    }

    private static int clamp(EffectDef def, int stage) {
        return Math.max(0, Math.min(stage, def.maxStage()));
    }

    /** Группа иммунитета: явная из JSON либо сам эффект. */
    public static String immunityGroup(EffectDef def) {
        String shared = def.immunity().sharedGroup();
        return shared == null || shared.isBlank() ? def.id() : shared;
    }
}
