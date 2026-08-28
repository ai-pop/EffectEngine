package ru.gardenxas.effectengine.service;

import net.minecraft.world.entity.LivingEntity;
import net.minecraftforge.event.entity.EntityMountEvent;
import net.minecraftforge.event.entity.living.LivingEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.entity.player.PlayerInteractEvent;
import net.minecraftforge.event.entity.item.ItemTossEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.Behavior;

/**
 * Серверная половина {@code deny_action}.
 *
 * <p>Клиент гасит ввод для отзывчивости, но верить ему нельзя: модифицированный клиент или
 * другой мод боевой механики может отправить действие всё равно. Здесь те же запреты
 * проверяются авторитетно — на событиях Forge, которые нельзя обойти со стороны клиента.
 *
 * <p>Прыжок отменить нельзя ({@code LivingJumpEvent} не отменяемый), поэтому импульс гасится:
 * визуально игрок «подламывается», но с места не сходит.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID)
public final class DenyEnforcer {

    private DenyEnforcer() {
    }

    /** Проверяет, запрещено ли действие хотя бы одним активным эффектом. */
    private static boolean denied(LivingEntity entity,
                                  java.util.function.Predicate<Behavior.DenyAction> what) {
        if (entity.level().isClientSide) {
            return false;
        }
        boolean[] hit = {false};
        EffectService.INSTANCE.forEachActive(entity, Behavior.DenyAction.class, da -> {
            if (what.test(da)) {
                hit[0] = true;
            }
        });
        return hit[0];
    }

    @SubscribeEvent
    public static void onJump(LivingEvent.LivingJumpEvent event) {
        LivingEntity entity = event.getEntity();
        if (denied(entity, Behavior.DenyAction::jump)) {
            var motion = entity.getDeltaMovement();
            entity.setDeltaMovement(motion.x, Math.min(motion.y, 0), motion.z);
            entity.hasImpulse = false;
        }
    }

    @SubscribeEvent
    public static void onAttack(AttackEntityEvent event) {
        if (denied(event.getEntity(), Behavior.DenyAction::attack)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseItem(PlayerInteractEvent.RightClickItem event) {
        if (denied(event.getEntity(), Behavior.DenyAction::useItem)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onUseBlock(PlayerInteractEvent.RightClickBlock event) {
        if (denied(event.getEntity(), Behavior.DenyAction::useItem)) {
            event.setUseItem(net.minecraftforge.eventbus.api.Event.Result.DENY);
        }
    }

    @SubscribeEvent
    public static void onMount(EntityMountEvent event) {
        if (event.getEntityMounting() instanceof LivingEntity living
                && event.isMounting()
                && denied(living, Behavior.DenyAction::mount)) {
            event.setCanceled(true);
        }
    }

    @SubscribeEvent
    public static void onToss(ItemTossEvent event) {
        if (denied(event.getPlayer(), Behavior.DenyAction::drop)) {
            event.setCanceled(true);
            // Отменённый выброс оставляет предмет «в воздухе» — возвращаем его в инвентарь.
            event.getPlayer().getInventory().add(event.getEntity().getItem());
        }
    }
}
