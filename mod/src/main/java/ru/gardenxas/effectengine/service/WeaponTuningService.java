package ru.gardenxas.effectengine.service;

import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.ThrownTrident;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingEquipmentChangeEvent;
import net.minecraftforge.event.entity.living.LivingHurtEvent;
import net.minecraftforge.event.entity.player.ItemTooltipEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.registries.ForgeRegistries;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.data.WeaponRule;

/**
 * Точечная настройка оружия по правилам {@code weapon_tuning.json} (ТЗ «Оружие»).
 *
 * <p>Три механики, все data-driven:
 * <ul>
 *   <li><b>Хват 1H/2H</b> — transient-модификаторы атрибутов, пока вторая рука пуста.
 *   Пересчёт по {@link LivingEquipmentChangeEvent}, фонового опроса нет;</li>
 *   <li><b>Пробитие брони Epic Knights</b> — абсолютное значение
 *   {@code WeaponType.armorPiercing}, ставится рефлексией со снимком исходных значений:
 *   перезагрузка конфига честно откатывает прежние правки, а не накапливает их;</li>
 *   <li><b>Снаряды</b> — бонусы урона/отбрасывания/пробития пишутся на стрелу в момент
 *   выстрела, поэтому смена оружия в полёте стрелы на итог не влияет.</li>
 * </ul>
 *
 * <p>Данные читаются из {@link EffectService#data()} по месту вызова. Это принципиально:
 * {@code reload} обновляет снимок атомарно, и сервису не нужна своя склейка с
 * перезагрузкой — устаревших правил здесь не остаётся никогда.
 */
public final class WeaponTuningService {

    public static final WeaponTuningService INSTANCE = new WeaponTuningService();

    private static final UUID GRIP_DAMAGE_UUID =
            UUID.nameUUIDFromBytes("effectengine:grip_damage".getBytes(StandardCharsets.UTF_8));
    private static final UUID GRIP_SPEED_UUID =
            UUID.nameUUIDFromBytes("effectengine:grip_speed".getBytes(StandardCharsets.UTF_8));
    private static final String GRIP_NAME = "effectengine_two_handed_grip";

    /** NBT-метки на стреле: пробитие (%) и отбрасывание (уровень, как у Punch). */
    private static final String TAG_PIERCING = "ee_armor_penetration";
    private static final String TAG_KNOCKBACK = "ee_knockback";
    private static final String TAG_TUNED = "ee_projectile_tuned";

    private static final String MAGISTU_WEAPON_CLASS = "com.magistuarmory.item.MedievalWeaponItem";
    private static final String MAGISTU_WEAPON_TYPE = "com.magistuarmory.item.WeaponType";

    /** Сырой (до брони) урон и процент пробития между LivingHurt и LivingDamage. */
    private final Map<LivingEntity, float[]> pendingPierce = new WeakHashMap<>();

    // --- состояние рефлексии по Epic Knights (мод может и отсутствовать) ---
    private boolean reflectionChecked;
    private Class<?> magistuWeaponClass;
    private Field weaponTypeField;
    private Field armorPiercingField;
    /** Исходные значения пробития у типов оружия — для чистого отката перед пересчётом. */
    private final Map<Object, Integer> piercingSnapshot = new IdentityHashMap<>();
    /** Снимок данных, под который рассчитаны патчи. Сравнение по ссылке — снимки неизменяемы. */
    private Object lastPatchedData;

    private WeaponTuningService() {
    }

    private RuntimeData data() {
        return EffectService.INSTANCE.data();
    }

    // ------------------------------------------------------------------ хват 1H/2H

    @SubscribeEvent
    public void onEquipmentChange(LivingEquipmentChangeEvent event) {
        if (event.getSlot().getType() != EquipmentSlot.Type.HAND) {
            return;
        }
        // Атрибуты считает сервер; клиенту их синхронизирует ванильный пакет атрибутов.
        // Клиентское применение здесь удвоило бы модификаторы на экране.
        if (event.getEntity().level().isClientSide) {
            return;
        }
        updateGrip(event.getEntity());
    }

    private void updateGrip(LivingEntity entity) {
        AttributeInstance damage = entity.getAttribute(Attributes.ATTACK_DAMAGE);
        AttributeInstance speed = entity.getAttribute(Attributes.ATTACK_SPEED);
        if (damage != null && damage.getModifier(GRIP_DAMAGE_UUID) != null) {
            damage.removeModifier(GRIP_DAMAGE_UUID);
        }
        if (speed != null && speed.getModifier(GRIP_SPEED_UUID) != null) {
            speed.removeModifier(GRIP_SPEED_UUID);
        }
        if (damage == null || speed == null || !data().settings().enabled()) {
            return;
        }
        // Пустой оффхэнд = двуручный хват. Щит, факел, любой предмет — хват одноручный.
        if (!entity.getOffhandItem().isEmpty()) {
            return;
        }
        WeaponRule gripRule = findGripRule(entity.getMainHandItem());
        if (gripRule == null) {
            return;
        }
        if (gripRule.grip().attackDamage() != 0) {
            damage.addTransientModifier(new AttributeModifier(GRIP_DAMAGE_UUID, GRIP_NAME,
                    gripRule.grip().attackDamage(), AttributeModifier.Operation.ADDITION));
        }
        if (gripRule.grip().attackSpeed() != 0) {
            speed.addTransientModifier(new AttributeModifier(GRIP_SPEED_UUID, GRIP_NAME,
                    gripRule.grip().attackSpeed(), AttributeModifier.Operation.ADDITION));
        }
        if (data().settings().debugLog()) {
            EffectEngine.LOG.info("[weapon] grip 2H for {} ({}): {} dmg, {} speed",
                    net.minecraftforge.registries.ForgeRegistries.ITEMS.getKey(
                            entity.getMainHandItem().getItem()),
                    entity.getName().getString(),
                    gripRule.grip().attackDamage(), gripRule.grip().attackSpeed());
        }
    }

    private WeaponRule findGripRule(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) {
            return null;
        }
        for (WeaponRule rule : data().weaponRules()) {
            if (rule.enabled() && rule.grip() != null && rule.matches(id.toString())) {
                return rule;
            }
        }
        return null;
    }

    /** Строка-подсказка о двуручном хвате в тултипе. Заодно показывает и текущий бонус. */
    @SubscribeEvent(priority = EventPriority.LOW)
    public void onTooltip(ItemTooltipEvent event) {
        WeaponRule rule = findGripRule(event.getItemStack());
        if (rule == null) {
            return;
        }
        String template = data().message("effectengine.weapon.grip");
        String line = template
                .replace("{dmg}", formatSigned(rule.grip().attackDamage()))
                .replace("{spd}", formatSigned(rule.grip().attackSpeed()));
        event.getToolTip().add(Component.literal(line).withStyle(ChatFormatting.DARK_GREEN));
    }

    // ------------------------------------------------------------------ снаряды

    /** Бонусы фиксируются на снаряде при вылете — момент, когда оружие ещё в руке. */
    @SubscribeEvent
    public void onArrowSpawn(EntityJoinLevelEvent event) {
        if (event.getLevel().isClientSide()) {
            return;
        }
        if (!(event.getEntity() instanceof AbstractArrow arrow) || arrow instanceof ThrownTrident) {
            return;
        }
        CompoundTag persistent = arrow.getPersistentData();
        // Предохранитель от двойного бонуса у стрел, поднятых из сохранения.
        if (persistent.getBoolean(TAG_TUNED)) {
            return;
        }
        if (!(arrow.getOwner() instanceof LivingEntity shooter)) {
            return;
        }
        WeaponRule rule = findProjectileRule(shooter.getMainHandItem());
        if (rule == null || !data().settings().enabled()) {
            return;
        }
        if (rule.projectileDamageBonus() != 0) {
            arrow.setBaseDamage(Math.max(0.0, arrow.getBaseDamage() + rule.projectileDamageBonus()));
        }
        if (rule.projectileKnockback() > 0) {
            persistent.putInt(TAG_KNOCKBACK, rule.projectileKnockback());
        }
        if (rule.projectileArmorPenetration() > 0) {
            persistent.putInt(TAG_PIERCING, rule.projectileArmorPenetration());
        }
        persistent.putBoolean(TAG_TUNED, true);
    }

    private WeaponRule findProjectileRule(ItemStack stack) {
        if (stack.isEmpty()) {
            return null;
        }
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        if (id == null) {
            return null;
        }
        for (WeaponRule rule : data().weaponRules()) {
            if (rule.enabled() && rule.hasProjectileTuning() && rule.matches(id.toString())) {
                return rule;
            }
        }
        return null;
    }

    /** LOWEST: считываем сырой урон после всех «верхних» модификаторов, но до брони. */
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public void onHurt(LivingHurtEvent event) {
        if (!(event.getSource().getDirectEntity() instanceof AbstractArrow arrow)) {
            return;
        }
        int pierce = arrow.getPersistentData().getInt(TAG_PIERCING);
        if (pierce > 0) {
            pendingPierce.put(event.getEntity(), new float[]{event.getAmount(), pierce});
        }
    }

    /**
     * Пробитие = те же проценты от доли урона, которую заблокировала броня, что и у
     * Epic Knights в ближнем бою. Здесь срабатывает уже после расчёта брони, поэтому
     * заблокированная часть известна точно: {@code raw - post}.
     */
    @SubscribeEvent(priority = EventPriority.LOW)
    public void onDamage(LivingDamageEvent event) {
        float[] pending = pendingPierce.remove(event.getEntity());
        if (pending != null && pending[1] > 0) {
            float post = event.getAmount();
            float blocked = Math.max(0.0f, pending[0] - post);
            float extra = blocked * pending[1] / 100.0f;
            if (extra > 0) {
                event.setAmount(post + extra);
                if (data().settings().debugLog()) {
                    EffectEngine.LOG.info("[weapon] projectile piercing {}% on {}: {} -> {}",
                            pending[1], event.getEntity().getName().getString(), post, post + extra);
                }
            }
        }
        Entity direct = event.getSource().getDirectEntity();
        if (direct instanceof AbstractArrow arrow) {
            int knockback = arrow.getPersistentData().getInt(TAG_KNOCKBACK);
            if (knockback > 0 && event.getAmount() > 0) {
                LivingEntity target = event.getEntity();
                target.knockback(0.5d * knockback,
                        direct.getX() - target.getX(), direct.getZ() - target.getZ());
            }
        }
    }

    // ------------------------------------------------------------------ пробитие Epic Knights

    @SubscribeEvent
    public void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ensurePiercingPatches();
        }
    }

    /** Клиентская сторона тоже патчится: тултип «пробитие N%» у Epic Knights читает то же поле. */
    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ensurePiercingPatches();
        }
    }

    /**
     * Применяет {@code armor_penetration_set} к типам оружия Epic Knights. Идемпотентно:
     * сначала откатывает свой же прежний патч по снимку, потом раскладывает заново по
     * актуальным правилам. Срабатывает один раз на снимок данных (сравнение по ссылке —
     * {@link RuntimeData} неизменяем), поэтому тик стоит пару сравнений.
     */
    private void ensurePiercingPatches() {
        RuntimeData data = data();
        if (data == lastPatchedData) {
            return;
        }
        lastPatchedData = data;
        if (!initReflection()) {
            return;
        }
        // Откат прежних значений: правило могли удалить или поменять процент.
        for (Map.Entry<Object, Integer> e : piercingSnapshot.entrySet()) {
            writePiercing(e.getKey(), e.getValue());
        }
        piercingSnapshot.clear();

        Map<Object, Integer> desired = new IdentityHashMap<>();
        int items = 0;
        for (WeaponRule rule : data.weaponRules()) {
            if (!rule.enabled() || rule.armorPenetrationSet() < 0) {
                continue;
            }
            for (Item item : ForgeRegistries.ITEMS) {
                if (!magistuWeaponClass.isInstance(item)) {
                    continue;
                }
                ResourceLocation id = ForgeRegistries.ITEMS.getKey(item);
                if (id == null || !rule.matches(id.toString())) {
                    continue;
                }
                Object weaponType = readField(weaponTypeField, item);
                if (weaponType != null) {
                    // При конфликте двух правил побеждает более раннее в файле — как у триггеров.
                    desired.putIfAbsent(weaponType, rule.armorPenetrationSet());
                    items++;
                }
            }
        }
        for (Map.Entry<Object, Integer> e : desired.entrySet()) {
            piercingSnapshot.put(e.getKey(), readPiercing(e.getKey()));
            writePiercing(e.getKey(), e.getValue());
        }
        if (!desired.isEmpty() || items > 0) {
            EffectEngine.LOG.info("[weapon] armor penetration overrides: {} weapon type(s), {} item base(s)",
                    desired.size(), items);
        }
    }

    private boolean initReflection() {
        if (reflectionChecked) {
            return magistuWeaponClass != null;
        }
        reflectionChecked = true;
        try {
            magistuWeaponClass = Class.forName(MAGISTU_WEAPON_CLASS);
            weaponTypeField = magistuWeaponClass.getDeclaredField("type");
            weaponTypeField.setAccessible(true);
            Class<?> weaponTypeClass = Class.forName(MAGISTU_WEAPON_TYPE);
            armorPiercingField = weaponTypeClass.getDeclaredField("armorPiercing");
            armorPiercingField.setAccessible(true);
        } catch (Throwable t) {
            magistuWeaponClass = null;
            EffectEngine.LOG.info("[weapon] Epic Knights обнаружить не удалось ({}); "
                    + "armor_penetration_set не применяется", t.getClass().getSimpleName());
        }
        return magistuWeaponClass != null;
    }

    private Object readField(Field field, Object target) {
        try {
            return field.get(target);
        } catch (Throwable t) {
            return null;
        }
    }

    private int readPiercing(Object weaponType) {
        try {
            return armorPiercingField.getInt(weaponType);
        } catch (Throwable t) {
            return 0;
        }
    }

    private void writePiercing(Object weaponType, int value) {
        try {
            armorPiercingField.setInt(weaponType, value);
        } catch (Throwable t) {
            EffectEngine.LOG.warn("[weapon] не удалось записать armorPiercing={}: {}",
                    value, t.toString());
        }
    }

    private static String formatSigned(double value) {
        String s = String.format(Locale.ROOT, "%+.2f", value);
        // 1.40 -> +1.4; +1.35 остаётся +1.35 — так читается лучше в тултипе.
        while (s.indexOf('.') >= 0 && s.endsWith("0")) {
            s = s.substring(0, s.length() - 1);
        }
        if (s.endsWith(".")) {
            s = s.substring(0, s.length() - 1);
        }
        return s;
    }
}
