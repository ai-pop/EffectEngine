package ru.gardenxas.effectengine.service;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingEntityUseItemEvent;
import net.minecraftforge.event.entity.living.LivingHealEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.living.MobEffectEvent;
import net.minecraftforge.event.entity.living.LivingExperienceDropEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.entity.player.PlayerXpEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.Behavior;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.Loader;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.data.Trigger;
import ru.gardenxas.effectengine.data.ValidationReport;
import ru.gardenxas.effectengine.effect.ModEffects;
import ru.gardenxas.effectengine.net.Net;
import ru.gardenxas.effectengine.net.StatePacket;

/**
 * Единая точка входа игровых событий. Живёт как синглтон на общей шине Forge — так же,
 * как {@code WeightService} в CarryWeight.
 *
 * <p>Держит текущий {@link RuntimeData}. При неудачной перезагрузке старый набор остаётся
 * в силе: сервер продолжает работать на последнем корректном конфиге, а не падает в пустой.
 */
public final class EffectService {

    public static final EffectService INSTANCE = new EffectService();

    /** Счётчик серверных тиков для опроса состояний. */
    private long pollTick;
    private final java.util.Set<UUID> wasSprinting = new java.util.HashSet<>();
    private final java.util.Set<UUID> wasBlocking = new java.util.HashSet<>();

    private final ImmunityTracker immunity = new ImmunityTracker();
    private final BehaviorRunner runner = new BehaviorRunner();
    private final EffectApplier applier = new EffectApplier(immunity);
    private final TriggerEngine triggers = new TriggerEngine(applier, immunity);

    private volatile RuntimeData data = RuntimeData.empty();
    private Path configDir;
    private MinecraftServer server;
    /** Сущности, у которых сейчас висит хоть один наш эффект — чтобы не обходить весь мир. */
    private final java.util.Set<UUID> tracked = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private EffectService() {
    }

    // ------------------------------------------------------------------ data

    public void adopt(RuntimeData loaded) {
        this.data = loaded;
        this.configDir = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get();
    }

    public RuntimeData data() {
        return data;
    }

    public ImmunityTracker immunity() {
        return immunity;
    }

    public BehaviorRunner runner() {
        return runner;
    }

    public TriggerEngine triggers() {
        return triggers;
    }

    public EffectApplier applier() {
        return applier;
    }

    /**
     * Перечитывает конфиг.
     *
     * <p>Набор эффектов при этом измениться не может: он уже в реестре Forge. Изменения в
     * составе {@code effects/} требуют перезапуска, и команда об этом честно сообщает.
     */
    public ReloadResult reload() {
        ValidationReport report = new ValidationReport();
        RuntimeData fresh;
        try {
            fresh = Loader.load(configDir, report);
        } catch (Exception e) {
            EffectEngine.LOG.error("reload failed", e);
            return new ReloadResult(false, "Загрузка провалилась: " + e.getMessage()
                    + "\nОстаётся прежний конфиг.", report);
        }
        if (!report.ok()) {
            return new ReloadResult(false, "Данные с ошибками, конфиг не заменён.", report);
        }
        String mismatch = ModEffects.checkSameSet(fresh);
        this.data = fresh;
        syncAll();
        String note = mismatch == null ? "" : "\n" + mismatch;
        return new ReloadResult(true, "Перезагружено: " + fresh.effects().size() + " эффект(ов), "
                + fresh.triggers().size() + " триггер(ов)." + note, report);
    }

    public record ReloadResult(boolean ok, String message, ValidationReport report) {
    }

    // ------------------------------------------------------------------ lifecycle

    @SubscribeEvent
    public void onRegisterCommands(net.minecraftforge.event.RegisterCommandsEvent event) {
        ru.gardenxas.effectengine.command.Commands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public void onServerStarted(ServerStartedEvent event) {
        this.server = event.getServer();
        if (data.settings().announceRegistryHash()) {
            EffectEngine.LOG.info("EffectEngine registry hash: {}", data.registryHash());
        }
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        this.server = null;
        immunity.clearAll();
        runner.clearAll();
        tracked.clear();
    }

    @SubscribeEvent
    public void onPlayerJoin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            Net.sendTo(player, StatePacket.of(data));
        }
    }

    private void syncAll() {
        if (server == null) {
            return;
        }
        StatePacket packet = StatePacket.of(data);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Net.sendTo(player, packet);
        }
    }

    // ------------------------------------------------------------------ tick

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END || server == null) {
            return;
        }
        immunity.tick();
        if (!data.settings().enabled()) {
            return;
        }
        pollTick++;
        pollStates();
        if (tracked.isEmpty()) {
            return;
        }
        List<UUID> gone = null;
        for (UUID id : tracked) {
            LivingEntity entity = find(id);
            if (entity == null || !entity.isAlive()) {
                if (gone == null) {
                    gone = new ArrayList<>();
                }
                gone.add(id);
                continue;
            }
            runner.tick(entity, data, immunity);
            if (!hasAny(entity)) {
                if (gone == null) {
                    gone = new ArrayList<>();
                }
                gone.add(id);
            }
        }
        if (gone != null) {
            for (UUID id : gone) {
                // Последний прогон, чтобы снять модификаторы и выдать иммунитет.
                LivingEntity entity = find(id);
                if (entity != null) {
                    runner.tick(entity, data, immunity);
                }
                tracked.remove(id);
                runner.forget(id);
            }
        }
    }

    /**
     * Опрос состояний, у которых нет своего события Forge: TICK, LOW_HEALTH, SPRINT_START,
     * BLOCK_START.
     *
     * <p>Обходятся только игроки: гонять сканирование по всем мобам мира ради «ауры» слишком
     * дорого, а триггеры такого рода в паках всегда про игрока. Частота задаётся в самом
     * триггере через {@code conditions.pollTicks}.
     */
    private void pollStates() {
        if (server == null || data == null || data.triggers().isEmpty()) {
            return;
        }
        boolean wantTick = false;
        boolean wantLowHealth = false;
        boolean wantSprint = false;
        boolean wantBlock = false;
        int poll = 20;
        for (Trigger t : data.triggers()) {
            if (!t.enabled()) {
                continue;
            }
            switch (t.event()) {
                case TICK -> {
                    wantTick = true;
                    poll = Math.min(poll, Math.max(1, t.conditions().pollTicks()));
                }
                case LOW_HEALTH -> wantLowHealth = true;
                case SPRINT_START -> wantSprint = true;
                case BLOCK_START -> wantBlock = true;
                default -> { }
            }
        }
        if (!wantTick && !wantLowHealth && !wantSprint && !wantBlock) {
            return;
        }
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            DamageSource generic = player.damageSources().generic();
            if (wantTick && pollTick % poll == 0) {
                triggers.onHit(player, generic, 0f, data, Trigger.Event.TICK, false);
            }
            if (wantLowHealth && pollTick % 10 == 0) {
                triggers.onHit(player, generic, 0f, data, Trigger.Event.LOW_HEALTH, false);
            }
            UUID id = player.getUUID();
            if (wantSprint) {
                boolean now = player.isSprinting();
                if (now && !wasSprinting.contains(id)) {
                    triggers.onHit(player, generic, 0f, data, Trigger.Event.SPRINT_START, false);
                }
                if (now) {
                    wasSprinting.add(id);
                } else {
                    wasSprinting.remove(id);
                }
            }
            if (wantBlock) {
                boolean now = player.isBlocking();
                if (now && !wasBlocking.contains(id)) {
                    triggers.onHit(player, generic, 0f, data, Trigger.Event.BLOCK_START, false);
                }
                if (now) {
                    wasBlocking.add(id);
                } else {
                    wasBlocking.remove(id);
                }
            }
        }
    }

    private LivingEntity find(UUID id) {
        if (server == null) {
            return null;
        }
        for (var level : server.getAllLevels()) {
            Entity e = level.getEntity(id);
            if (e instanceof LivingEntity living) {
                return living;
            }
        }
        return null;
    }

    private boolean hasAny(LivingEntity entity) {
        for (String id : data.effectOrder()) {
            MobEffect effect = ModEffects.get(id);
            if (effect != null && entity.hasEffect(effect)) {
                return true;
            }
        }
        return false;
    }

    @SubscribeEvent
    public void onEffectAdded(MobEffectEvent.Added event) {
        if (isOurs(event.getEffectInstance()) && !event.getEntity().level().isClientSide) {
            tracked.add(event.getEntity().getUUID());
        }
    }

    // ------------------------------------------------------------------ combat

    /**
     * Броски делаются на {@code LivingDamageEvent}: урон здесь уже уменьшен бронёй и резистами,
     * и событие не сработает, если удар отменили раньше (щит, неуязвимость, отмена другим модом).
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public void onDamage(LivingDamageEvent event) {
        LivingEntity target = event.getEntity();
        if (target.level().isClientSide || event.getAmount() <= 0) {
            return;
        }
        Trigger.Event kind = classify(event.getSource());
        triggers.onHit(target, event.getSource(), event.getAmount(), data, kind, data.settings().debugLog());
        if (kind != Trigger.Event.ANY_DAMAGE) {
            triggers.onHit(target, event.getSource(), event.getAmount(), data, Trigger.Event.ANY_DAMAGE,
                    false);
        }
    }

    private static Trigger.Event classify(DamageSource source) {
        if (source.is(net.minecraft.tags.DamageTypeTags.IS_EXPLOSION)) {
            return Trigger.Event.EXPLOSION;
        }
        if (source.is(net.minecraft.tags.DamageTypeTags.IS_FALL)) {
            return Trigger.Event.FALL;
        }
        if (source.is(net.minecraft.tags.DamageTypeTags.IS_FIRE)) {
            return Trigger.Event.FIRE;
        }
        if (source.is(net.minecraft.tags.DamageTypeTags.IS_DROWNING)) {
            return Trigger.Event.DROWN;
        }
        if (source.is(net.minecraft.world.damagesource.DamageTypes.STARVE)) {
            return Trigger.Event.STARVE;
        }
        Entity direct = source.getDirectEntity();
        if (direct instanceof Projectile) {
            return Trigger.Event.PROJECTILE_HIT;
        }
        String type = source.typeHolder().unwrapKey().map(k -> k.location().toString()).orElse("");
        if (type.contains("magic") || type.contains("spell") || type.startsWith("irons_spellbooks:")) {
            return Trigger.Event.SPELL_HIT;
        }
        if (direct instanceof LivingEntity) {
            return Trigger.Event.MELEE_HIT;
        }
        return Trigger.Event.ANY_DAMAGE;
    }

    /** Глубокая рана: множитель входящего лечения. */
    /**
     * Обходит поведения нужного типа во всех активных стадиях сущности.
     *
     * <p>Одна точка входа вместо копии цикла в каждом обработчике: любой новый примитив,
     * который живёт «пока эффект висит», подключается сюда одной строкой.
     */
    public <T extends Behavior> void forEachActive(LivingEntity entity, Class<T> type,
                                                   java.util.function.Consumer<T> action) {
        if (data == null) {
            return;
        }
        for (String id : data.effectOrder()) {
            MobEffect effect = ModEffects.get(id);
            if (effect == null) {
                continue;
            }
            MobEffectInstance active = entity.getEffect(effect);
            if (active == null) {
                continue;
            }
            EffectDef def = data.effect(id);
            EffectDef.Stage stage = def == null ? null : def.stage(active.getAmplifier());
            if (stage == null) {
                continue;
            }
            for (Behavior b : stage.behaviors()) {
                if (type.isInstance(b)) {
                    action.accept(type.cast(b));
                }
            }
        }
    }

    /**
     * Множитель подбираемых сфер опыта (experience_modifier.orbMultiplier): ванильный подбор
     * отменяем и начисляем своё, иначе сфера применит исходное значение. Множители нескольких
     * активных эффектов перемножаются. Множитель <= 0 игнорируем намеренно: дебафф не должен
     * безвозвратно съедать чужие сферы, иначе это гриферский примитив против невиноватых.
     */
    @SubscribeEvent
    public void onExperiencePickup(PlayerXpEvent.PickupXp event) {
        net.minecraft.world.entity.player.Player player = event.getEntity();
        if (player.level().isClientSide || data == null) {
            return;
        }
        double[] multiplier = {1.0};
        boolean[] active = {false};
        forEachActive(player, Behavior.ExperienceMod.class, em -> {
            multiplier[0] *= em.orbMultiplier().evalConstant();
            active[0] = true;
        });
        if (!active[0] || multiplier[0] == 1.0 || multiplier[0] <= 0) {
            return;
        }
        net.minecraft.world.entity.ExperienceOrb orb = event.getOrb();
        int boosted = Math.max(1, (int) Math.floor(orb.getValue() * multiplier[0]));
        event.setCanceled(true);
        player.take(orb, 1);
        orb.discard();
        player.giveExperiencePoints(boosted);
        player.level().playSound(null, player.getX(), player.getY(), player.getZ(),
                net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP,
                net.minecraft.sounds.SoundSource.PLAYERS, 0.1F,
                0.5F * ((player.getRandom().nextFloat() - player.getRandom().nextFloat()) * 0.7F + 1.8F));
    }

    /**
     * Множитель опыта, выпадающего с убитых носителем существ (killMultiplier).
     * 0 — честный «добыча без опыта» (в отличие от сфер: здесь это свой убитый моб).
     */
    @SubscribeEvent
    public void onExperienceDrop(LivingExperienceDropEvent event) {
        net.minecraft.world.entity.player.Player player = event.getAttackingPlayer();
        if (player == null || player.level().isClientSide || data == null) {
            return;
        }
        double[] multiplier = {1.0};
        boolean[] active = {false};
        forEachActive(player, Behavior.ExperienceMod.class, em -> {
            multiplier[0] *= em.killMultiplier().evalConstant();
            active[0] = true;
        });
        if (!active[0] || multiplier[0] == 1.0) {
            return;
        }
        int dropped = multiplier[0] <= 0 ? 0
                : Math.max(1, (int) Math.round(event.getDroppedExperience() * multiplier[0]));
        event.setDroppedExperience(dropped);
    }

    @SubscribeEvent
    public void onHeal(LivingHealEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide) {
            return;
        }
        float[] mul = {1.0f};
        forEachActive(entity, Behavior.HealModifier.class,
                hm -> mul[0] *= (float) hm.multiplier().evalConstant());
        float multiplier = mul[0];
        if (multiplier != 1.0f) {
            float result = event.getAmount() * multiplier;
            if (result <= 0) {
                event.setCanceled(true);
            } else {
                event.setAmount(result);
            }
        }
    }

    /**
     * Исходящий урон носителя ({@code damage_modifier}) и вампиризм атакующего
     * ({@code lifesteal} с {@code reverse=true}).
     */
    @SubscribeEvent(priority = EventPriority.HIGH)
    public void onOutgoingDamage(LivingHurtEvent event) {
        LivingEntity victim = event.getEntity();
        if (victim.level().isClientSide) {
            return;
        }
        boolean melee = event.getSource().getDirectEntity() instanceof LivingEntity;
        boolean ranged = event.getSource().getDirectEntity() instanceof Projectile;

        if (event.getSource().getEntity() instanceof LivingEntity attacker) {
            float[] mul = {1.0f};
            forEachActive(attacker, Behavior.DamageModifier.class, dm -> {
                if (dm.onlyMelee() && !melee) {
                    return;
                }
                if (dm.onlyRanged() && !ranged) {
                    return;
                }
                mul[0] *= (float) dm.multiplier().evalConstant();
            });
            // Добивание: жертва ниже порога здоровья → множитель исходящего урона.
            float victimFrac = victim.getHealth() / Math.max(1f, victim.getMaxHealth());
            forEachActive(attacker, Behavior.ExecuteBonus.class, eb -> {
                if (victimFrac <= eb.belowFraction()) {
                    mul[0] *= (float) eb.multiplier().evalConstant();
                }
            });
            if (mul[0] != 1.0f) {
                event.setAmount(Math.max(0, event.getAmount() * mul[0]));
            }
            float amount = event.getAmount();
            forEachActive(attacker, Behavior.Lifesteal.class, ls -> {
                if (ls.reverse()) {
                    attacker.heal((float) (amount * ls.fraction().evalConstant()));
                }
            });
        }

        // Входящий урон носителя: уязвимость и «обратная» кража здоровья.
        float[] vmul = {1.0f};
        String damageType = event.getSource().typeHolder().unwrapKey()
                .map(k -> k.location().toString()).orElse("");
        forEachActive(victim, Behavior.VulnerabilityModifier.class, vm -> {
            if (!vm.damageTypes().isEmpty() && !vm.damageTypes().contains(damageType)) {
                return;
            }
            vmul[0] *= (float) vm.multiplier().evalConstant();
        });
        if (vmul[0] != 1.0f) {
            event.setAmount(Math.max(0, event.getAmount() * vmul[0]));
        }
        // Щит-пулы поглощают уже умноженный урон, после всех модификаторов.
        float absorbed = runner.absorbShields(victim, event.getAmount(), data);
        if (absorbed > 0) {
            event.setAmount(Math.max(0, event.getAmount() - absorbed));
        }
        if (event.getSource().getEntity() instanceof LivingEntity attacker) {
            float amount = event.getAmount();
            forEachActive(victim, Behavior.Lifesteal.class, ls -> {
                if (!ls.reverse()) {
                    attacker.heal((float) (amount * ls.fraction().evalConstant()));
                }
            });
            // Возвратка: «шипы» бьют атакующего долей нанесённого ему урона.
            forEachActive(victim, Behavior.ReflectDamage.class, rd -> {
                float back = (float) (amount * rd.fraction().evalConstant());
                if (back > 0.01f && attacker != victim) {
                    attacker.hurt(victim.damageSources().thorns(victim), back);
                }
            });
        }
    }

    /**
     * Иммунитет к урону и спасение от смерти — самая ранняя точка бойцовского конвейера,
     * до брони и резистов. Обрабатывается до бросков триггеров на SHIELD_BLOCK: отменённый
     * удар до полоски урона не доходит никогда.
     */
    @SubscribeEvent(priority = EventPriority.HIGHEST)
    public void onLivingAttack(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide || data == null) {
            return;
        }
        String damageType = event.getSource().typeHolder().unwrapKey()
                .map(k -> k.location().toString()).orElse("");
        boolean[] immune = {false};
        forEachActive(entity, Behavior.DamageImmunity.class, di -> {
            if (di.damageTypes().isEmpty() || di.damageTypes().contains(damageType)) {
                immune[0] = true;
            }
        });
        if (immune[0]) {
            event.setCanceled(true);
            return;
        }
        if (event.getAmount() < entity.getHealth()) {
            return; // не смертельный удар, спасать нечего
        }
        long now = entity.level().getGameTime();
        boolean[] saved = {false};
        forEachActive(entity, Behavior.DeathSave.class, ds -> {
            if (saved[0]
                    || (!ds.damageTypes().isEmpty() && !ds.damageTypes().contains(damageType))) {
                return;
            }
            if (runner.deathSaveReady(entity, ds, now)) {
                saved[0] = true;
                runner.markDeathSaveUsed(entity, now);
                event.setCanceled(true);
                float healthLeft = Math.max(0.5f, (float) ds.healthLeft().evalConstant());
                entity.setHealth(Math.min(healthLeft, entity.getMaxHealth()));
            }
        });
    }

    /** «Неприметность»: моб не выбирает носителя aggro_control(deter) своей целью. */
    @SubscribeEvent
    public void onMobTarget(net.minecraftforge.event.entity.living.LivingChangeTargetEvent event) {
        LivingEntity target = event.getNewTarget();
        if (target == null || target.level().isClientSide || data == null) {
            return;
        }
        boolean[] deter = {false};
        forEachActive(target, Behavior.AggroControl.class, ac -> {
            if ("deter".equals(ac.mode())) {
                deter[0] = true;
            }
        });
        if (deter[0]) {
            event.setCanceled(true);
        }
    }

    /** Событие KILL: носитель добил другое существо. */
    @SubscribeEvent
    public void onKill(LivingDeathEvent event) {
        if (event.getEntity().level().isClientSide || data == null) {
            return;
        }
        if (event.getSource().getEntity() instanceof LivingEntity killer) {
            triggers.onHit(killer, event.getSource(), 0f, data, Trigger.Event.KILL,
                    data.settings().debugLog());
        }
    }

    /** Событие CONSUME_ITEM. */
    @SubscribeEvent
    public void onConsume(LivingEntityUseItemEvent.Finish event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide || data == null) {
            return;
        }
        triggers.onHit(entity, entity.damageSources().generic(), 0f, data,
                Trigger.Event.CONSUME_ITEM, false);
    }

    /** Событие SHIELD_BLOCK. */
    @SubscribeEvent
    public void onShieldBlock(net.minecraftforge.event.entity.living.LivingAttackEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide || data == null || !entity.isBlocking()) {
            return;
        }
        triggers.onHit(entity, event.getSource(), event.getAmount(), data,
                Trigger.Event.SHIELD_BLOCK, false);
    }

    /** Событие CRITICAL_HIT. */
    @SubscribeEvent
    public void onCritical(net.minecraftforge.event.entity.player.CriticalHitEvent event) {
        if (event.getEntity().level().isClientSide || data == null) {
            return;
        }
        if (event.isVanillaCritical() && event.getTarget() instanceof LivingEntity target) {
            triggers.onHit(target, target.damageSources().playerAttack(event.getEntity()),
                    (float) event.getDamageModifier(), data, Trigger.Event.CRITICAL_HIT, false);
        }
    }

    @SubscribeEvent
    public void onDeath(LivingDeathEvent event) {
        LivingEntity entity = event.getEntity();
        if (entity.level().isClientSide) {
            return;
        }
        UUID id = entity.getUUID();
        if (data.settings().clearOnDeath()) {
            for (String effectId : data.effectOrder()) {
                MobEffect effect = ModEffects.get(effectId);
                EffectDef def = data.effect(effectId);
                if (effect != null && (def == null || !def.persistsThroughDeath())) {
                    entity.removeEffect(effect);
                }
            }
            immunity.clear(id);
        }
        runner.forget(id);
        triggers.forget(id);
        tracked.remove(id);
    }

    private boolean isOurs(MobEffectInstance instance) {
        return instance != null
                && instance.getEffect() instanceof ru.gardenxas.effectengine.effect.DataEffect;
    }

    public void track(LivingEntity entity) {
        tracked.add(entity.getUUID());
    }

    public boolean isTracked(UUID id) {
        return tracked.contains(id);
    }

    /** Игроки, на которых сейчас действует хоть один эффект — для оверлея и отладки. */
    public int trackedCount() {
        return tracked.size();
    }
}
