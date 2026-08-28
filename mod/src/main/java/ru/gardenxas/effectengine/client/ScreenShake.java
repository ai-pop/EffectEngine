package ru.gardenxas.effectengine.client;

import net.minecraft.client.Minecraft;
import net.minecraft.util.Mth;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ViewportEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.gardenxas.effectengine.EffectEngine;

/**
 * Тряска камеры для {@code screen_effect.shake}.
 *
 * <p>Реализована через углы вьюпорта, а не через смещение позиции: игрок остаётся там же,
 * трясётся только взгляд, поэтому тряска не ломает прицеливание физически и не рассинхронит
 * положение с сервером.
 *
 * <p>Частота намеренно «рваная» — два синуса с несоизмеримыми периодами, иначе колебание
 * читается как ровное покачивание, а не как удар по голове.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID, value = Dist.CLIENT)
public final class ScreenShake {

    private ScreenShake() {
    }

    @SubscribeEvent
    public static void onComputeCameraAngles(ViewportEvent.ComputeCameraAngles event) {
        double amplitude = ClientState.shakeAmplitude();
        if (amplitude <= 0) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.isPaused()) {
            return;
        }
        // Время в тиках с учётом partialTick — иначе на высоком FPS тряска «ступенчатая».
        double t = (mc.player.tickCount + event.getPartialTick()) * 0.9;
        double scale = amplitude * Math.min(1.0, ClientState.hud().overlayIntensity());

        float yaw = (float) (Math.sin(t) * scale * 2.0);
        float pitch = (float) (Math.sin(t * 1.7 + 1.3) * scale * 1.5);
        float roll = (float) (Math.sin(t * 2.3) * scale * 3.0);

        event.setYaw(event.getYaw() + yaw);
        event.setPitch(Mth.clamp(event.getPitch() + pitch, -90f, 90f));
        event.setRoll(event.getRoll() + roll);
    }
}
