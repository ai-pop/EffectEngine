package ru.gardenxas.effectengine.client;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterGuiOverlaysEvent;
import net.minecraftforge.client.gui.overlay.ForgeGui;
import net.minecraftforge.client.gui.overlay.VanillaGuiOverlay;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.effect.ModEffects;
import ru.gardenxas.effectengine.net.StatePacket;

/**
 * Индикатор активных эффектов и экранные оверлеи.
 *
 * <p>Отрисовка целиком управляется {@code hud.json}: администратор может выключить оверлеи,
 * тряску или римские цифры, не трогая мод.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD)
public final class HudOverlay {

    private static final String[] ROMAN = {"I", "II", "III", "IV", "V", "VI", "VII", "VIII"};

    private HudOverlay() {
    }

    @SubscribeEvent
    public static void register(RegisterGuiOverlaysEvent event) {
        event.registerBelow(VanillaGuiOverlay.CHAT_PANEL.id(), "combat_effects", HudOverlay::render);
    }

    private static void render(ForgeGui gui,
                               GuiGraphics graphics, float partialTick, int width, int height) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = mc.player;
        if (player == null || mc.options.hideGui) {
            return;
        }
        var hud = ClientState.hud();
        List<Active> active = collect(player);
        if (active.isEmpty()) {
            return;
        }
        if (hud.overlaysEnabled()) {
            drawOverlays(graphics, active, width, height, hud.overlayIntensity());
        }
        drawList(mc, graphics, active, width, height, hud);
    }

    private record Active(StatePacket.Entry entry, int stage, int duration) {
    }

    private static List<Active> collect(LocalPlayer player) {
        List<Active> list = new ArrayList<>();
        for (StatePacket.Entry entry : ClientState.all()) {
            MobEffect effect = ModEffects.get(entry.id());
            if (effect == null) {
                continue;
            }
            MobEffectInstance instance = player.getEffect(effect);
            if (instance != null) {
                list.add(new Active(entry, instance.getAmplifier(), instance.getDuration()));
            }
        }
        return list;
    }

    /** Цветная виньетка по краям экрана — самый заметный сигнал, что что-то висит. */
    private static void drawOverlays(GuiGraphics graphics, List<Active> active, int width, int height,
                                     double globalIntensity) {
        for (Active a : active) {
            for (StatePacket.Overlay overlay : a.entry().overlays()) {
                if (overlay.stage() != a.stage()) {
                    continue;
                }
                double intensity = overlay.intensity() * globalIntensity;
                if (overlay.pulse()) {
                    long time = System.currentTimeMillis();
                    intensity *= 0.65 + 0.35 * Math.sin(time / 400.0);
                }
                int alpha = (int) Math.max(0, Math.min(255, intensity * 255));
                if (alpha <= 2) {
                    continue;
                }
                vignette(graphics, width, height, (overlay.color() & 0xFFFFFF) | (alpha << 24));
            }
        }
    }

    /** Градиент от краёв к центру: четыре полосы вместо текстуры, чтобы не тянуть ресурсы. */
    private static void vignette(GuiGraphics graphics, int width, int height, int argb) {
        int band = Math.max(24, Math.min(width, height) / 6);
        int transparent = argb & 0x00FFFFFF;
        graphics.fillGradient(0, 0, width, band, argb, transparent);
        graphics.fillGradient(0, height - band, width, height, transparent, argb);
        for (int i = 0; i < band; i++) {
            int a = (int) (((argb >>> 24) & 0xFF) * (1.0 - (double) i / band));
            int color = (argb & 0xFFFFFF) | (a << 24);
            graphics.fill(i, band, i + 1, height - band, color);
            graphics.fill(width - i - 1, band, width - i, height - band, color);
        }
    }

    /** Список активных эффектов в правом верхнем углу. */
    private static void drawList(Minecraft mc, GuiGraphics graphics, List<Active> active, int width,
                                 int height, ru.gardenxas.effectengine.data.RuntimeData.Hud hud) {
        int y = 6;
        for (Active a : active) {
            String name = Component.translatable(a.entry().nameKey()).getString();
            StringBuilder sb = new StringBuilder(name);
            if (hud.showStageNumerals() && a.entry().stages() > 1) {
                sb.append(' ').append(numeral(a.stage(), hud.stageIndicator()));
            }
            if (hud.showTimer()) {
                sb.append("  ").append(time(a.duration()));
            }
            String text = sb.toString();
            int textWidth = mc.font.width(text);
            int x = width - textWidth - 8;
            graphics.fill(x - 3, y - 2, width - 4, y + 10, 0x66000000);
            graphics.drawString(mc.font, text, x, y, a.entry().color() | 0xFF000000, true);
            y += 13;
        }
    }

    private static String numeral(int stage, String style) {
        if ("arabic".equalsIgnoreCase(style)) {
            return String.valueOf(stage + 1);
        }
        return stage >= 0 && stage < ROMAN.length ? ROMAN[stage] : String.valueOf(stage + 1);
    }

    private static String time(int ticks) {
        int seconds = ticks / 20;
        return String.format("%d:%02d", seconds / 60, seconds % 60);
    }
}
