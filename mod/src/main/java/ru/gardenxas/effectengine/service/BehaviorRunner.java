package ru.gardenxas.effectengine.service;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSetActionBarTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetSubtitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitleTextPacket;
import net.minecraft.network.protocol.game.ClientboundSetTitlesAnimationPacket;
import net.minecraft.network.protocol.game.ClientboundStopSoundPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.core.particles.DustParticleOptions;
import net.minecraft.core.particles.ParticleOptions;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.food.FoodData;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.registries.ForgeRegistries;
import ru.gardenxas.effectengine.EffectEngine;
import org.joml.Vector3f;
import ru.gardenxas.effectengine.data.Behavior;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.Json;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.effect.Attributes;
import ru.gardenxas.effectengine.effect.DataEffect;
import ru.gardenxas.effectengine.effect.ModEffects;

/**
 * Исполняет примитивы поведения на серверном тике.
 *
 * <p>Собственный тик вместо ванильного {@code applyEffectTick} нужен по двум причинам:
 * ванильный интервал жёстко завязан на amplifier, а нам нужен произвольный из JSON; и точка
 * отсчёта интервала должна быть моментом наложения, иначе первый удар кровотечения приходит
 * не через 5 секунд, а когда совпадут остатки таймера.
 */
public final class BehaviorRunner {

    /** Сколько тиков прошло с наложения — ключ «сущность + эффект». */
    private final Map<UUID, Map<String, Integer>> elapsed = new HashMap<>();
    /** Стадия, на которой эффект был в прошлый тик: нужна, чтобы поймать переход. */
    private final Map<UUID, Map<String, Integer>> lastStage = new HashMap<>();
    /** Текущий запас щит-пулов: сущность → эффект → остаток поглощения. */
    private final Map<UUID, Map<String, Double>> shieldPools = new HashMap<>();
    /** Игровое время последнего просевшего через щит удара — точка отсчёта перезарядки. */
    private final Map<UUID, Map<String, Long>> shieldLastHit = new HashMap<>();
    /** Игровое время последнего срабатывания death_save на сущности (кулдаун общий). */
    private final Map<UUID, Long> deathSaveUsed = new HashMap<>();

    /** Обслуживает одну сущность за тик. */
    public void tick(LivingEntity entity, RuntimeData data, ImmunityTracker immunity) {
        UUID id = entity.getUUID();
        Map<String, Integer> counters = elapsed.computeIfAbsent(id, k -> new HashMap<>());
        Map<String, Integer> stages = lastStage.computeIfAbsent(id, k -> new HashMap<>());

        for (String effectId : data.effectOrder()) {
            EffectDef def = data.effect(effectId);
            MobEffect effect = ModEffects.get(effectId);
            if (effect == null) {
                continue;
            }
            MobEffectInstance active = entity.getEffect(effect);
            if (active == null) {
                // Эффект только что спал — выдаём иммунитет, убираем модификаторы и щит-пул.
                if (counters.remove(effectId) != null) {
                    Integer was = stages.remove(effectId);
                    onExpire(entity, def, was == null ? 0 : was, data);
                    immunity.grant(id, EffectApplier.immunityGroup(def), def.immunity().afterExpireTicks());
                    Map<String, Double> pools = shieldPools.get(id);
                    if (pools != null) {
                        pools.remove(effectId);
                    }
                    Map<String, Long> hits = shieldLastHit.get(id);
                    if (hits != null) {
                        hits.remove(effectId);
                    }
                }
                continue;
            }

            int stage = active.getAmplifier();
            Integer previous = stages.put(effectId, stage);
            int t;
            if (previous == null || previous != stage) {
                // Наложение или переход стадии: отсчёт интервалов начинается заново.
                t = 0;
                counters.put(effectId, 0);
                applyStageAttributes(entity, def, stage, previous);
                onEnter(entity, def, def.stage(stage), data);
            } else {
                t = counters.merge(effectId, 1, Integer::sum);
            }
            run(entity, def, def.stage(stage), t, data);
        }
    }

    private void run(LivingEntity entity, EffectDef def, EffectDef.Stage stage, int t, RuntimeData data) {
        if (stage == null) {
            return;
        }
        for (Behavior b : stage.behaviors()) {
            if (b instanceof Behavior.PeriodicDamage pd) {
                boolean due = pd.firstTickImmediate() ? t % pd.intervalTicks() == 0
                        : t > 0 && t % pd.intervalTicks() == 0;
                if (due) {
                    damage(entity, def, pd);
                }
            } else if (b instanceof Behavior.Immobilize im) {
                immobilize(entity, im, t, stage.durationTicks());
            } else if (b instanceof Behavior.Particles p) {
                if (p.intervalTicks() > 0 && t % p.intervalTicks() == 0) {
                    particles(entity, p);
                }
            } else if (b instanceof Behavior.PeriodicHeal ph) {
                boolean due = ph.firstTickImmediate() ? t % ph.intervalTicks() == 0
                        : t > 0 && t % ph.intervalTicks() == 0;
                if (due) {
                    entity.heal((float) ph.amount().evalConstant());
                }
            } else if (b instanceof Behavior.Ignite ig) {
                if (t == 0) {
                    entity.setSecondsOnFire(ig.seconds());
                }
            } else if (b instanceof Behavior.Knockback kb) {
                if (t == 0) {
                    knockback(entity, kb);
                }
            } else if (b instanceof Behavior.VanillaEffect ve) {
                // Продлевается каждые полсекунды, чтобы ванильный эффект жил ровно столько,
                // сколько наш, и гас вместе с ним.
                if (t % 10 == 0) {
                    vanillaEffect(entity, ve);
                }
            } else if (b instanceof Behavior.DenyAction da) {
                if (t % 10 == 0) {
                    denyAction(entity, da, stage.durationTicks());
                }
                enforceDeny(entity, da);
            } else if (b instanceof Behavior.ScreenEffect se) {
                // Тряска обновляется раз в секунду: клиент сам гасит её между пакетами.
                if (se.shake() > 0 && t % 20 == 0
                        && entity instanceof net.minecraft.server.level.ServerPlayer player) {
                    ru.gardenxas.effectengine.net.Net.toPlayer(player,
                            new ru.gardenxas.effectengine.net.ShakePacket(se.shake(), 25));
                }
            } else if (b instanceof Behavior.RunCommand rc) {
                if (t == 0 && "apply".equals(rc.on())) {
                    runCommand(entity, rc);
                }
            } else if (b instanceof Behavior.ShieldPool sp) {
                rechargeShield(entity, def, sp);
            } else if (b instanceof Behavior.AggroControl ac) {
                if ("taunt".equals(ac.mode()) && t % 20 == 0) {
                    tauntAround(entity);
                }
            } else if (b instanceof Behavior.FoodModifier fm) {
                if (t > 0 && t % fm.intervalTicks() == 0) {
                    foodModifier(entity, fm);
                }
            } else if (b instanceof Behavior.ExperienceMod em) {
                if (em.xp() != 0 && t > 0 && t % em.intervalTicks() == 0
                        && entity instanceof Player player) {
                    player.giveExperiencePoints(em.xp());
                }
            } else if (b instanceof Behavior.DurabilityModifier dm) {
                if (t > 0 && t % dm.intervalTicks() == 0) {
                    durability(entity, dm);
                }
            } else if (b instanceof Behavior.Glow) {
                // Продлеваем каждые полсекунды: свечение живёт ровно столько, сколько стадия.
                if (t % 10 == 0) {
                    entity.addEffect(new MobEffectInstance(
                            net.minecraft.world.effect.MobEffects.GLOWING, 20, 0,
                            false, false, false));
                }
            } else if (b instanceof Behavior.ParticleTrail trail) {
                if (trail.intervalTicks() > 0 && t % trail.intervalTicks() == 0) {
                    particleTrail(entity, trail);
                }
            } else if (b instanceof Behavior.SoundLoop loop) {
                // Включая t == 0: петля начинает звучать сразу с наложения.
                if (t % loop.intervalTicks() == 0) {
                    soundLoop(entity, loop);
                }
            } else if (b instanceof Behavior.TitleText tt) {
                if (t > 0 && t % tt.intervalTicks() == 0) {
                    titleText(entity, tt);
                }
            }
        }
    }

    /**
     * Тиковая перезарядка щит-пула. Пул инициализируется полным при появлении эффекта
     * (первая встреча с записью), после каждого пропущенного через него урона перезарядка
     * встаёт на паузу {@code rechargeDelayTicks}.
     */
    private void rechargeShield(LivingEntity entity, EffectDef def, Behavior.ShieldPool sp) {
        Map<String, Double> pools = shieldPools.computeIfAbsent(entity.getUUID(), k -> new HashMap<>());
        double cap = Math.max(0.0, sp.capacity().evalConstant());
        Double current = pools.get(def.id());
        if (current == null) {
            pools.put(def.id(), cap);
            return;
        }
        long now = entity.level().getGameTime();
        long lastHit = shieldLastHit
                .computeIfAbsent(entity.getUUID(), k -> new HashMap<>())
                .getOrDefault(def.id(), Long.MIN_VALUE / 2);
        if (now - lastHit < sp.rechargeDelayTicks()) {
            return;
        }
        double next = Math.min(cap, current + sp.rechargePerTick().evalConstant());
        if (next != current) {
            pools.put(def.id(), next);
        }
    }

    /**
     * Поглощение входящего урона щит-пулами сущности. Щиты расходуются в порядке
     * {@code effectOrder} (порядок файлов в паке): сначала у первого эффекта, потом у второго.
     *
     * @return сколько урона съедено щитами.
     */
    public float absorbShields(LivingEntity entity, float amount, RuntimeData data) {
        if (amount <= 0) {
            return 0f;
        }
        Map<String, Double> pools = shieldPools.computeIfAbsent(entity.getUUID(), k -> new HashMap<>());
        float remaining = amount;
        float absorbed = 0f;
        long now = entity.level().getGameTime();
        for (String id : data.effectOrder()) {
            EffectDef def = data.effect(id);
            MobEffect effect = ModEffects.get(id);
            if (def == null || effect == null) {
                continue;
            }
            MobEffectInstance inst = entity.getEffect(effect);
            if (inst == null) {
                continue;
            }
            EffectDef.Stage stage = def.stage(inst.getAmplifier());
            if (stage == null) {
                continue;
            }
            for (Behavior b : stage.behaviors()) {
                if (!(b instanceof Behavior.ShieldPool sp)) {
                    continue;
                }
                double pool = pools.computeIfAbsent(id, k -> Math.max(0.0, sp.capacity().evalConstant()));
                if (pool <= 0) {
                    continue;
                }
                double used = Math.min(pool, remaining);
                pools.put(id, pool - used);
                remaining -= (float) used;
                absorbed += (float) used;
                shieldLastHit.computeIfAbsent(entity.getUUID(), k -> new HashMap<>()).put(id, now);
                if (remaining <= 0) {
                    return absorbed;
                }
            }
        }
        return absorbed;
    }

    /** Текущий остаток щит-пула эффекта — для {@code /effectengine explain}. */
    public double shieldLeft(LivingEntity entity, String effectId) {
        Map<String, Double> pools = shieldPools.get(entity.getUUID());
        return pools == null ? 0.0 : pools.getOrDefault(effectId, 0.0);
    }

    /** Таунт: мобы в радиусе 12 без явной цели переключаются на носителя. */
    private void tauntAround(LivingEntity entity) {
        for (net.minecraft.world.entity.Mob mob : entity.level().getEntitiesOfClass(
                net.minecraft.world.entity.Mob.class, entity.getBoundingBox().inflate(12.0),
                m -> m != entity && m.isAlive())) {
            mob.setTarget(entity);
        }
    }

    /** death_save готов: кулдаун помечается игровым временем последнего спасения. */
    public boolean deathSaveReady(LivingEntity entity, Behavior.DeathSave ds, long gameTime) {
        Long last = deathSaveUsed.get(entity.getUUID());
        return last == null || gameTime - last >= ds.cooldownTicks();
    }

    /** Отметить срабатывание death_save. */
    public void markDeathSaveUsed(LivingEntity entity, long gameTime) {
        deathSaveUsed.put(entity.getUUID(), gameTime);
    }

    /** Рывок: {@code awayFromAttacker} разворачивает вектор от направления взгляда. */
    public void knockback(LivingEntity entity, Behavior.Knockback kb) {
        double strength = kb.strength().evalConstant();
        double vertical = kb.vertical().evalConstant();
        Vec3 dir = entity.getLookAngle().normalize();
        if (kb.awayFromAttacker()) {
            dir = dir.reverse();
        }
        entity.setDeltaMovement(entity.getDeltaMovement()
                .add(dir.x * strength, vertical, dir.z * strength));
        entity.hurtMarked = true;
    }

    /** Выдаёт ванильный (или чужой) эффект на время нашего. */
    public void vanillaEffect(LivingEntity entity, Behavior.VanillaEffect ve) {
        MobEffect effect = ForgeRegistries.MOB_EFFECTS.getValue(new ResourceLocation(ve.id()));
        if (effect == null) {
            return;
        }
        entity.addEffect(new MobEffectInstance(effect, 20, ve.amplifier(), false,
                ve.showParticles(), ve.showParticles()));
    }

    /** Команда от имени сервера с позиции носителя. */
    public void runCommand(LivingEntity entity, Behavior.RunCommand rc) {
        if (entity.getRandom().nextDouble() >= rc.chance()
                || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        var server = level.getServer();
        String cmd = rc.command()
                .replace("@self", entity.getUUID().toString())
                .replace("{name}", entity.getName().getString());
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withSuppressedOutput()
                        .withPermission(4).withPosition(entity.position())
                        .withLevel(level), cmd);
    }

    /**
     * Серверная половина {@code deny_action}: сообщает клиенту, что именно запрещено.
     * Пакет уходит реже, чем раз в тик — на клиенте блокировка живёт по своему таймеру.
     */
    private void denyAction(LivingEntity entity, Behavior.DenyAction da, int duration) {
        if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
            ru.gardenxas.effectengine.net.Net.toPlayer(player,
                    new ru.gardenxas.effectengine.net.DenyPacket(Math.max(duration, 20),
                            da.jump(), da.sprint(), da.attack(), da.useItem(), da.mount(),
                            da.elytra(), da.swapHands(), da.drop()));
        }
    }

    /**
     * Серверная страховка: то, что клиент мог обойти читом или другим модом, гасится и здесь.
     * Спринт и элитры проверяются каждый тик, потому что их включает сам клиент.
     */
    private void enforceDeny(LivingEntity entity, Behavior.DenyAction da) {
        if (da.sprint() && entity.isSprinting()) {
            entity.setSprinting(false);
        }
        // stopFallFlying() объявлен в Player, а не в LivingEntity — у мобов элитр нет.
        if (da.elytra() && entity.isFallFlying()
                && entity instanceof net.minecraft.world.entity.player.Player player) {
            player.stopFallFlying();
        }
        if (da.mount() && entity.isPassenger()) {
            entity.stopRiding();
        }
    }

    // ------------------------------------------------------------------ primitives

    private void damage(LivingEntity entity, EffectDef def, Behavior.PeriodicDamage pd) {
        float amount = (float) pd.amount().evalConstant();
        if (amount <= 0) {
            return;
        }
        // Урон эффекта не должен запускать окно неуязвимости: иначе тик кровотечения
        // на полсекунды делает цель невосприимчивой к ударам противника.
        int invulnerable = entity.invulnerableTime;
        if (pd.bypassInvulnerability()) {
            entity.invulnerableTime = 0;
        }
        entity.hurt(source(entity, pd.damageType()), amount);
        if (pd.bypassInvulnerability()) {
            entity.invulnerableTime = invulnerable;
        }
    }

    private void immobilize(LivingEntity entity, Behavior.Immobilize im, int t, int duration) {
        if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
            // Пакет шлётся не каждый тик: блокировка на клиенте живёт по собственному
            // таймеру, ей нужно лишь периодическое подтверждение на случай потери пакета.
            if (t % 10 == 0) {
                ru.gardenxas.effectengine.net.Net.sendTo(player,
                        new ru.gardenxas.effectengine.net.ControlPacket(
                                Math.max(1, duration - t), im.allowCameraRotation(),
                                im.allowAttack(), im.allowItemUse()));
            }
        }
        if (im.cancelVelocity()) {
            Vec3 v = entity.getDeltaMovement();
            // Вертикальная составляющая сохраняется, иначе цель зависает в воздухе,
            // если её оглушили в прыжке или на краю блока.
            entity.setDeltaMovement(0, Math.min(v.y, 0), 0);
            entity.hasImpulse = true;
        }
        entity.setSprinting(false);
        if (im.dismount() && entity.isPassenger()) {
            entity.stopRiding();
        }
    }

    public void particles(LivingEntity entity, Behavior.Particles p) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        ParticleOptions options = particleOptions(p);
        level.sendParticles(options, entity.getX(), entity.getY() + entity.getBbHeight() * 0.6,
                entity.getZ(), p.count(), p.spread(), p.spread() * 0.5, p.spread(), 0.02);
    }

    private static ParticleOptions particleOptions(Behavior.Particles p) {
        String type = p.type().toLowerCase(java.util.Locale.ROOT);
        if (type.endsWith("dust")) {
            int rgb = Json.color(p.color(), 0xFF8B0000);
            return new DustParticleOptions(new Vector3f(
                    ((rgb >> 16) & 0xFF) / 255f, ((rgb >> 8) & 0xFF) / 255f, (rgb & 0xFF) / 255f), 1.0f);
        }
        var particle = ForgeRegistries.PARTICLE_TYPES.getValue(new ResourceLocation(type));
        if (particle instanceof ParticleOptions options) {
            return options;
        }
        return ParticleTypes.DAMAGE_INDICATOR;
    }

    /**
     * Стадийные атрибуты. Ванильный масштаб по amplifier линейный, поэтому «−60 % на всех
     * стадиях» или произвольные значения по стадиям приходится ставить руками.
     */
    private void applyStageAttributes(LivingEntity entity, EffectDef def, int stage, Integer previous) {
        if (def.stages().size() <= 1) {
            return; // уже висит как ванильный модификатор эффекта
        }
        if (previous != null) {
            removeStageAttributes(entity, def, previous);
        }
        EffectDef.Stage s = def.stage(stage);
        if (s == null) {
            return;
        }
        for (Behavior b : s.behaviors()) {
            if (!(b instanceof Behavior.AttributeMod mod)) {
                continue;
            }
            Attribute attribute = Attributes.find(mod.attribute());
            if (attribute == null) {
                continue;
            }
            AttributeInstance inst = entity.getAttribute(attribute);
            if (inst == null) {
                continue;
            }
            UUID uuid = Attributes.uuid(def.id(), mod, stage);
            inst.removeModifier(uuid);
            inst.addTransientModifier(new AttributeModifier(uuid,
                    "effectengine:" + def.id() + ":" + stage, mod.amount().evalConstant(),
                    DataEffect.operation(mod.operation())));
        }
    }

    private void removeStageAttributes(LivingEntity entity, EffectDef def, int stage) {
        EffectDef.Stage s = def.stage(stage);
        if (s == null) {
            return;
        }
        for (Behavior b : s.behaviors()) {
            if (!(b instanceof Behavior.AttributeMod mod)) {
                continue;
            }
            Attribute attribute = Attributes.find(mod.attribute());
            if (attribute == null) {
                continue;
            }
            AttributeInstance inst = entity.getAttribute(attribute);
            if (inst != null) {
                inst.removeModifier(Attributes.uuid(def.id(), mod, stage));
            }
        }
    }

    /**
     * Единая точка входа для {@code on_enter}: вызывается из тика, когда стадия впервые
     * увидена. Работает одинаково для триггера, ванильной {@code /effect} и каскада
     * {@code apply_effect}.
     */
    private void onEnter(LivingEntity entity, EffectDef def, EffectDef.Stage stage,
                         RuntimeData data) {
        if (stage == null) {
            return;
        }
        for (Behavior b : stage.onEnter()) {
            if (b instanceof Behavior.Sound snd) {
                sound(entity, snd);
            } else if (b instanceof Behavior.Particles p) {
                particles(entity, p);
            } else if (b instanceof Behavior.Knockback kb) {
                knockback(entity, kb);
            } else if (b instanceof Behavior.Ignite ig) {
                entity.setSecondsOnFire(ig.seconds());
            } else if (b instanceof Behavior.RunCommand rc) {
                runCommand(entity, rc);
            } else if (b instanceof Behavior.VanillaEffect ve) {
                vanillaEffect(entity, ve);
            } else if (b instanceof Behavior.ApplyEffect ae) {
                if (entity.getRandom().nextDouble() < ae.chance()) {
                    EffectDef other = data.effect(ae.id().contains(":")
                            ? ae.id().substring(ae.id().indexOf(':') + 1) : ae.id());
                    if (other != null) {
                        EffectService.INSTANCE.applier().apply(entity, other, ae.stage());
                    }
                }
            } else {
                instant(entity, b);
            }
        }
    }

    /**
     * Моментальные примитивы пачки C: одинаково исполняются из on_enter и on_expire.
     * Отдельный метод, чтобы обе цепочки диспетчеризации не расползались копипастой.
     */
    private static void instant(LivingEntity entity, Behavior b) {
        if (b instanceof Behavior.TeleportBlink tb) {
            teleportBlink(entity, tb);
        } else if (b instanceof Behavior.Leap lp) {
            leap(entity, lp);
        } else if (b instanceof Behavior.SpawnEntity se) {
            spawnEntity(entity, se);
        } else if (b instanceof Behavior.SpawnProjectile sp) {
            spawnProjectile(entity, sp);
        } else if (b instanceof Behavior.ItemCooldown ic) {
            itemCooldown(entity, ic);
        } else if (b instanceof Behavior.TitleText tt) {
            titleText(entity, tt);
        }
    }

    /** food_modifier: правки голода/насыщения; exhaustion — каноничный ванильный слив. */
    private static void foodModifier(LivingEntity entity, Behavior.FoodModifier fm) {
        if (!(entity instanceof Player player)) {
            return; // у мобов голода нет — не ошибка, просто не их примитив
        }
        FoodData food = player.getFoodData();
        if (fm.food() != 0) {
            food.setFoodLevel(Mth.clamp(food.getFoodLevel() + fm.food(), 0, 20));
        }
        if (fm.saturation() != 0) {
            food.setSaturation(Mth.clamp(food.getSaturationLevel() + fm.saturation(), 0.0F, 20.0F));
        }
        if (fm.exhaustion() != 0) {
            food.addExhaustion(fm.exhaustion());
        }
    }

    /** durability: лом/починка предметов по целевой группе слотов. */
    private static void durability(LivingEntity entity, Behavior.DurabilityModifier dm) {
        switch (dm.target()) {
            case "main_hand" -> durabilitySlot(entity, entity.getItemInHand(InteractionHand.MAIN_HAND),
                    InteractionHand.MAIN_HAND, null, dm.amount());
            case "off_hand" -> durabilitySlot(entity, entity.getItemInHand(InteractionHand.OFF_HAND),
                    InteractionHand.OFF_HAND, null, dm.amount());
            case "hands" -> {
                durabilitySlot(entity, entity.getItemInHand(InteractionHand.MAIN_HAND),
                        InteractionHand.MAIN_HAND, null, dm.amount());
                durabilitySlot(entity, entity.getItemInHand(InteractionHand.OFF_HAND),
                        InteractionHand.OFF_HAND, null, dm.amount());
            }
            case "armor" -> {
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    if (slot.getType() == EquipmentSlot.Type.ARMOR) {
                        durabilitySlot(entity, entity.getItemBySlot(slot), null, slot, dm.amount());
                    }
                }
            }
            default -> {
                durabilitySlot(entity, entity.getItemInHand(InteractionHand.MAIN_HAND),
                        InteractionHand.MAIN_HAND, null, dm.amount());
                durabilitySlot(entity, entity.getItemInHand(InteractionHand.OFF_HAND),
                        InteractionHand.OFF_HAND, null, dm.amount());
                for (EquipmentSlot slot : EquipmentSlot.values()) {
                    if (slot.getType() == EquipmentSlot.Type.ARMOR) {
                        durabilitySlot(entity, entity.getItemBySlot(slot), null, slot, dm.amount());
                    }
                }
            }
        }
    }

    /** Один слот прочности: минус — лом через hurtAndBreak (чары/анимация), плюс — починка. */
    private static void durabilitySlot(LivingEntity entity, ItemStack stack, InteractionHand hand,
                                       EquipmentSlot slot, int amount) {
        if (stack.isEmpty() || !stack.isDamageableItem()) {
            return;
        }
        if (amount < 0) {
            stack.hurtAndBreak(-amount, entity, e -> {
                if (hand != null) {
                    e.broadcastBreakEvent(hand);
                } else {
                    e.broadcastBreakEvent(slot);
                }
            });
        } else if (stack.isDamaged()) {
            stack.setDamageValue(Math.max(0, stack.getDamageValue() - amount));
        }
    }

    /** particle_trail: эмиссия в режимной точке; onlyMoving глушит эмиссию у стоячего. */
    private static void particleTrail(LivingEntity entity, Behavior.ParticleTrail trail) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        if (trail.onlyMoving()) {
            double dx = entity.getX() - entity.xo;
            double dy = entity.getY() - entity.yo;
            double dz = entity.getZ() - entity.zo;
            if (dx * dx + dy * dy + dz * dz < 1.0E-6) {
                return;
            }
        }
        ParticleOptions options = particleOptions(new Behavior.Particles(
                trail.type(), trail.color(), trail.count(), trail.intervalTicks(), trail.spread()));
        double y = switch (trail.mode()) {
            case "eye" -> entity.getEyeY();
            case "body" -> entity.getY() + entity.getBbHeight() * 0.5;
            default -> entity.getY() + 0.05;
        };
        level.sendParticles(options, entity.getX(), y, entity.getZ(), trail.count(),
                trail.spread(), trail.spread() * 0.5, trail.spread(), 0.0);
    }

    /** sound_loop: очередной прогон петли в позиции носителя. */
    private static void soundLoop(LivingEntity entity, Behavior.SoundLoop loop) {
        SoundEvent event = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation(loop.event()));
        if (event == null) {
            EffectEngine.LOG.warn("sound_loop: неизвестный звук \"{}\" — пропущен", loop.event());
            return;
        }
        entity.level().playSound(null, entity.getX(), entity.getY(), entity.getZ(), event,
                SoundSource.PLAYERS, loop.volume(), loop.pitch());
    }

    /** title_text: мгновенная отправка title/subtitle/actionbar носителю-игроку. */
    private static void titleText(LivingEntity entity, Behavior.TitleText tt) {
        if (!(entity instanceof net.minecraft.server.level.ServerPlayer player)) {
            return;
        }
        var connection = player.connection;
        connection.send(new ClientboundSetTitlesAnimationPacket(
                tt.fadeInTicks(), tt.stayTicks(), tt.fadeOutTicks()));
        Component text = component(tt.text());
        switch (tt.mode()) {
            case "title" -> connection.send(new ClientboundSetTitleTextPacket(text));
            case "subtitle" -> connection.send(new ClientboundSetSubtitleTextPacket(text));
            default -> connection.send(new ClientboundSetActionBarTextPacket(text));
        }
    }

    /** Амперсанд-коды {@code &6&l} -> §-формат: привычный синтаксис для авторов пакетов. */
    private static Component component(String raw) {
        StringBuilder out = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '&' && i + 1 < raw.length()
                    && "0123456789abcdefklmnorABCDEFKLMNOR".indexOf(raw.charAt(i + 1)) >= 0) {
                out.append('§');
            } else {
                out.append(c);
            }
        }
        return Component.literal(out.toString());
    }

    /** item_cooldown: ставка/снятие ванильного кулдауна предметов. */
    private static void itemCooldown(LivingEntity entity, Behavior.ItemCooldown ic) {
        if (!(entity instanceof Player player)) {
            return;
        }
        for (String id : ic.items()) {
            Item item = ForgeRegistries.ITEMS.getValue(new ResourceLocation(id));
            if (item == null) {
                EffectEngine.LOG.warn("item_cooldown: неизвестный предмет \"{}\" — пропущен", id);
                continue;
            }
            if (ic.clear()) {
                player.getCooldowns().removeCooldown(item);
            } else {
                player.getCooldowns().addCooldown(item, ic.ticks());
            }
        }
    }

    /**
     * {@code teleport_blink}: луч от глаз до первого блока, перенос чуть не доходя.
     * Сквозь стены специально не мигаем: иначе примитив превращается в чит-фазер.
     */
    private static void teleportBlink(LivingEntity entity, Behavior.TeleportBlink tb) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        Vec3 eye = entity.getEyePosition();
        Vec3 look = entity.getLookAngle();
        Vec3 end = eye.add(look.scale(tb.distance()));
        BlockHitResult hit = level.clip(new ClipContext(eye, end, ClipContext.Block.COLLIDER,
                ClipContext.Fluid.NONE, entity));
        Vec3 target = hit.getType() == HitResult.Type.MISS ? end
                : hit.getLocation().subtract(look.scale(0.6));
        if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
            player.connection.teleport(target.x, target.y, target.z,
                    entity.getYRot(), entity.getXRot());
        } else {
            entity.teleportTo(target.x, target.y, target.z);
        }
        entity.resetFallDistance();
    }

    /** {@code leap}: горизонтальный импульс по взгляду + вертикаль. */
    private static void leap(LivingEntity entity, Behavior.Leap lp) {
        Vec3 look = entity.getLookAngle();
        Vec3 flat = new Vec3(look.x, 0.0, look.z);
        if (flat.lengthSqr() < 1.0E-4) {
            return;
        }
        flat = flat.normalize();
        entity.setDeltaMovement(entity.getDeltaMovement().add(
                flat.x * lp.forward(), lp.up(), flat.z * lp.forward()));
        entity.hasImpulse = true;
    }

    /** {@code spawn_entity}: {@code count} сущностей с разбросом вокруг носителя. */
    private static void spawnEntity(LivingEntity entity, Behavior.SpawnEntity se) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(se.entityId()));
        if (type == null) {
            EffectEngine.LOG.warn("spawn_entity: неизвестный тип \"{}\" — примитив пропущен",
                    se.entityId());
            return;
        }
        for (int i = 0; i < se.count(); i++) {
            Entity spawned;
            try {
                spawned = type.create(level);
            } catch (RuntimeException e) {
                EffectEngine.LOG.warn("spawn_entity: не удалось создать \"{}\": {}",
                        se.entityId(), e.toString());
                return;
            }
            if (spawned == null) {
                return;
            }
            applySnbt(spawned, se.nbt());
            double ox = se.spread() > 0 ? (level.getRandom().nextDouble() - 0.5) * 2.0 * se.spread() : 0.0;
            double oz = se.spread() > 0 ? (level.getRandom().nextDouble() - 0.5) * 2.0 * se.spread() : 0.0;
            spawned.moveTo(entity.getX() + ox, entity.getY() + se.offsetY(), entity.getZ() + oz,
                    entity.getYRot(), 0.0F);
            level.addFreshEntity(spawned);
        }
    }

    /** {@code spawn_projectile}: снаряд из глаз носителя по направлению взгляда. */
    private static void spawnProjectile(LivingEntity entity, Behavior.SpawnProjectile sp) {
        if (!(entity.level() instanceof ServerLevel level)) {
            return;
        }
        EntityType<?> type = ForgeRegistries.ENTITY_TYPES.getValue(new ResourceLocation(sp.entityId()));
        if (type == null) {
            EffectEngine.LOG.warn("spawn_projectile: неизвестный тип \"{}\" — примитив пропущен",
                    sp.entityId());
            return;
        }
        Entity spawned;
        try {
            spawned = type.create(level);
        } catch (RuntimeException e) {
            EffectEngine.LOG.warn("spawn_projectile: не удалось создать \"{}\": {}",
                    sp.entityId(), e.toString());
            return;
        }
        if (spawned == null) {
            return;
        }
        applySnbt(spawned, sp.nbt());
        spawned.moveTo(entity.getX(), entity.getEyeY() - 0.1, entity.getZ(),
                entity.getYRot(), entity.getXRot());
        if (spawned instanceof Projectile projectile) {
            projectile.setOwner(entity);
            projectile.shootFromRotation(entity, entity.getXRot(), entity.getYRot(), 0.0F,
                    (float) sp.speed(), (float) sp.inaccuracy());
        }
        level.addFreshEntity(spawned);
    }

    /** Применяет SNBT-строку к свежесозданной сущности; мусор в строке — варн в лог, не краш. */
    private static void applySnbt(Entity target, String snbt) {
        if (snbt.isEmpty()) {
            return;
        }
        try {
            target.load(TagParser.parseTag(snbt));
        } catch (Exception e) {
            EffectEngine.LOG.warn("spawn_*: ошибка в SNBT \"{}\": {}", snbt, e.toString());
        }
    }

    private void onExpire(LivingEntity entity, EffectDef def, int stage, RuntimeData data) {
        removeStageAttributes(entity, def, stage);
        EffectDef.Stage s = def.stage(stage);
        if (s == null) {
            return;
        }
        // Снимаем блокировку управления немедленно, не дожидаясь клиентского таймера.
        if (entity instanceof net.minecraft.server.level.ServerPlayer player
                && s.behaviors().stream().anyMatch(b -> b instanceof Behavior.Immobilize)) {
            ru.gardenxas.effectengine.net.Net.sendTo(player,
                    new ru.gardenxas.effectengine.net.ControlPacket(0, true, true, true));
        }
        // Запреты и тряска снимаются сразу: клиентский таймер мог бы додержать их лишнюю секунду.
        if (entity instanceof net.minecraft.server.level.ServerPlayer player) {
            if (s.behaviors().stream().anyMatch(b -> b instanceof Behavior.DenyAction)) {
                ru.gardenxas.effectengine.net.Net.toPlayer(player,
                        new ru.gardenxas.effectengine.net.DenyPacket(0, false, false, false,
                                false, false, false, false, false));
            }
            if (s.behaviors().stream().anyMatch(
                    b -> b instanceof Behavior.ScreenEffect se && se.shake() > 0)) {
                ru.gardenxas.effectengine.net.Net.toPlayer(player,
                        new ru.gardenxas.effectengine.net.ShakePacket(0, 0));
            }
            // Звуковые петли глушим сразу: дорожка не должна доигрывать поверх снятого эффекта.
            for (Behavior b : s.behaviors()) {
                if (b instanceof Behavior.SoundLoop loop) {
                    player.connection.send(new ClientboundStopSoundPacket(
                            new ResourceLocation(loop.event()), SoundSource.PLAYERS));
                }
            }
        }
        for (Behavior b : s.onExpire()) {
            if (b instanceof Behavior.Sound snd) {
                sound(entity, snd);
            } else if (b instanceof Behavior.Particles p) {
                particles(entity, p);
            } else if (b instanceof Behavior.Knockback kb) {
                knockback(entity, kb);
            } else if (b instanceof Behavior.Ignite ig) {
                entity.setSecondsOnFire(ig.seconds());
            } else if (b instanceof Behavior.RunCommand rc) {
                runCommand(entity, rc);
            } else if (b instanceof Behavior.VanillaEffect ve) {
                vanillaEffect(entity, ve);
            } else {
                instant(entity, b);
            }
        }
    }

    public void sound(LivingEntity entity, Behavior.Sound snd) {
        SoundEvent event = ForgeRegistries.SOUND_EVENTS.getValue(new ResourceLocation(snd.event()));
        if (event == null) {
            return;
        }
        entity.level().playSound(null, entity.blockPosition(), event, SoundSource.PLAYERS,
                snd.volume(), snd.pitch());
    }

    /** Источник урона из {@code data/effectengine/damage_type/}; фолбэк — generic. */
    private static DamageSource source(LivingEntity entity, String typeId) {
        try {
            Holder<DamageType> type = entity.level().registryAccess()
                    .registryOrThrow(Registries.DAMAGE_TYPE)
                    .getHolderOrThrow(ResourceKey.create(Registries.DAMAGE_TYPE,
                            new ResourceLocation(typeId)));
            return new DamageSource(type);
        } catch (RuntimeException e) {
            return entity.damageSources().generic();
        }
    }

    public void forget(UUID entity) {
        elapsed.remove(entity);
        lastStage.remove(entity);
        shieldPools.remove(entity);
        shieldLastHit.remove(entity);
        deathSaveUsed.remove(entity);
    }

    public void clearAll() {
        elapsed.clear();
        lastStage.clear();
        shieldPools.clear();
        shieldLastHit.clear();
        deathSaveUsed.clear();
    }

    /** Тики с наложения — для {@code /effectengine explain}. */
    public int elapsed(UUID entity, String effectId) {
        Map<String, Integer> map = elapsed.get(entity);
        return map == null ? -1 : map.getOrDefault(effectId, -1);
    }
}
