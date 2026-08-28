package ru.gardenxas.effectengine.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.InputEvent;
import net.minecraftforge.client.event.MovementInputUpdateEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.net.DenyPacket;

/**
 * Клиентская половина оглушения.
 *
 * <p>Гасится именно ввод, а не позиция: игрок остаётся на месте, но камера свободна,
 * как требует ТЗ. Полёт стрелы, откидывание взрывом и прочие внешние силы продолжают
 * действовать — обездвиживание не означает неуязвимость к физике.
 *
 * <p>Обходится без миксинов. Если мод боевой механики (combatroll, bettercombat) сумеет
 * пробить блокировку рывком, сюда добавится точечный миксин на его обработчик.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID, value = Dist.CLIENT)
public final class InputLock {

    private InputLock() {
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            ClientState.tick();
        }
    }

    /** Основной перехват: обнуляет вектор движения до того, как его увидит игрок. */
    @SubscribeEvent
    public static void onMovementInput(MovementInputUpdateEvent event) {
        if (!ClientState.locked()) {
            return;
        }
        var input = event.getInput();
        input.leftImpulse = 0;
        input.forwardImpulse = 0;
        input.up = false;
        input.down = false;
        input.left = false;
        input.right = false;
        input.jumping = false;
        input.shiftKeyDown = false;

        LocalPlayer player = Minecraft.getInstance().player;
        if (player != null) {
            player.setSprinting(false);
        }
    }

    /** Блокировка атаки и использования предмета, если это задано в JSON. */
    @SubscribeEvent
    public static void onClick(InputEvent.InteractionKeyMappingTriggered event) {
        boolean denyAttack = ClientState.denied(DenyPacket::attack);
        boolean denyUse = ClientState.denied(DenyPacket::useItem);

        if (ClientState.locked()) {
            denyAttack |= !ClientState.attackAllowed();
            denyUse |= !ClientState.itemUseAllowed();
        }
        if (event.isAttack() && denyAttack) {
            event.setSwingHand(false);
            event.setCanceled(true);
        } else if (event.isUseItem() && denyUse) {
            event.setSwingHand(false);
            event.setCanceled(true);
        }
    }

    /**
     * Клиентская половина {@code deny_action}.
     *
     * <p>Прыжок и спринт гасятся здесь же, во вводе: если ждать серверной проверки, игрок
     * успевает оторваться от земли и получается «залипающий» прыжок.
     */
    @SubscribeEvent
    public static void onDenyMovement(MovementInputUpdateEvent event) {
        var input = event.getInput();
        if (ClientState.denied(DenyPacket::jump)) {
            input.jumping = false;
        }
        if (ClientState.denied(DenyPacket::sprint)) {
            LocalPlayer player = Minecraft.getInstance().player;
            if (player != null && player.isSprinting()) {
                player.setSprinting(false);
            }
        }
    }

    /** Запрет смены рук и выбрасывания предмета. */
    @SubscribeEvent
    public static void onKey(InputEvent.Key event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }
        if (ClientState.denied(DenyPacket::swapHands)
                && mc.options.keySwapOffhand.matches(event.getKey(), event.getScanCode())) {
            mc.options.keySwapOffhand.consumeClick();
        }
        if (ClientState.denied(DenyPacket::drop)
                && mc.options.keyDrop.matches(event.getKey(), event.getScanCode())) {
            mc.options.keyDrop.consumeClick();
        }
    }
}
