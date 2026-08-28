package ru.gardenxas.effectengine.client;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.net.ControlPacket;
import ru.gardenxas.effectengine.net.StatePacket;

/**
 * Клиентское зеркало серверных данных. Заполняется пакетом при входе и после {@code reload}.
 *
 * <p>До прихода пакета значения по умолчанию безопасны: HUD рисуется, оверлеев нет,
 * управление не заблокировано.
 */
public final class ClientState {

    private static RuntimeData.Hud hud = RuntimeData.Hud.defaults();
    private static Map<String, StatePacket.Entry> effects = Map.of();
    private static Map<String, String> messages = Map.of();

    /** Оставшиеся тики блокировки управления. */
    private static int lockTicks;
    private static boolean allowCamera = true;
    private static boolean allowAttack;
    private static boolean allowItemUse;

    private ClientState() {
    }

    public static void accept(StatePacket packet) {
        hud = packet.hud();
        Map<String, StatePacket.Entry> map = new LinkedHashMap<>();
        for (StatePacket.Entry e : packet.effects()) {
            map.put(e.id(), e);
        }
        effects = Map.copyOf(map);
        messages = packet.messages();
        // Набор иконок мог измениться вместе с конфигом — старые пути больше не актуальны.
        StageIcons.clearCache();
    }

    /** Оставшиеся тики запрета действий и его флаги. */
    private static int denyTicks;
    private static ru.gardenxas.effectengine.net.DenyPacket deny;

    /** Текущая амплитуда тряски экрана и остаток её длительности. */
    private static double shakeAmplitude;
    private static int shakeTicks;

    public static void denyActions(ru.gardenxas.effectengine.net.DenyPacket packet) {
        denyTicks = packet.durationTicks();
        deny = packet;
    }

    public static void shake(double amplitude, int ticks) {
        shakeAmplitude = amplitude;
        shakeTicks = ticks;
    }

    public static boolean denied(java.util.function.Predicate<
            ru.gardenxas.effectengine.net.DenyPacket> what) {
        return denyTicks > 0 && deny != null && what.test(deny);
    }

    public static double shakeAmplitude() {
        return shakeTicks > 0 ? shakeAmplitude : 0;
    }

    public static void lockControls(ControlPacket packet) {
        lockTicks = packet.durationTicks();
        allowCamera = packet.allowCamera();
        allowAttack = packet.allowAttack();
        allowItemUse = packet.allowItemUse();
    }

    /** Вызывается раз в клиентский тик. */
    public static void tick() {
        if (lockTicks > 0) {
            lockTicks--;
        }
        if (denyTicks > 0) {
            denyTicks--;
        }
        if (shakeTicks > 0) {
            shakeTicks--;
        }
    }

    public static boolean locked() {
        return lockTicks > 0;
    }

    public static boolean cameraAllowed() {
        return allowCamera;
    }

    public static boolean attackAllowed() {
        return allowAttack;
    }

    public static boolean itemUseAllowed() {
        return allowItemUse;
    }

    public static RuntimeData.Hud hud() {
        return hud;
    }

    public static StatePacket.Entry effect(String id) {
        return effects.get(id);
    }

    public static List<StatePacket.Entry> all() {
        return List.copyOf(effects.values());
    }

    public static String message(String key) {
        return messages.getOrDefault(key, key);
    }
}
