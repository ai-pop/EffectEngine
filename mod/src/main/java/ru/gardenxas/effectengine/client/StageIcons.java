package ru.gardenxas.effectengine.client;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.EffectRenderingInventoryScreen;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RegisterClientReloadListenersEvent;
import net.minecraftforge.client.extensions.common.IClientMobEffectExtensions;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.net.StatePacket;

/**
 * Своя иконка на каждую стадию эффекта.
 *
 * <p>Ваниль выбирает текстуру по идентификатору эффекта и ничего не знает про {@code amplifier},
 * поэтому у трёх стадий кровотечения была бы одна картинка на всех. Forge разрешает перехватить
 * отрисовку через {@link IClientMobEffectExtensions} — здесь это единственное, для чего он нужен.
 *
 * <p>Порядок поиска текстуры для стадии {@code n} (нумерация с единицы):
 * <ol>
 *   <li>явный {@code icon} у стадии в JSON;</li>
 *   <li>{@code textures/mob_effect/<id>_<n>.png}, если такой файл есть в ресурсах;</li>
 *   <li>{@code icon} самого эффекта — обычная одна иконка на все стадии.</li>
 * </ol>
 * Второй пункт даёт админу добавить постадийные иконки, просто положив файлы рядом: править
 * JSON не нужно. Отсутствие файла не ошибка — молча берётся общая иконка.
 *
 * <p>Класс клиентский. Загружается только когда Forge вызывает
 * {@code MobEffect#initializeClient}, поэтому на выделенном сервере не трогается вовсе.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID, value = Dist.CLIENT,
        bus = Mod.EventBusSubscriber.Bus.MOD)
public final class StageIcons {

    /**
     * Кэш результатов поиска: дёргать менеджер ресурсов на каждый кадр отрисовки инвентаря —
     * лишняя работа.
     *
     * <p>Сбрасывается в двух случаях, и оба обязательны:
     * <ul>
     *   <li>пришёл новый {@link StatePacket} — набор иконок мог измениться вместе с конфигом;</li>
     *   <li>перезагрузились ресурсы (F3+T, включение или смена ресурспака) — путь тот же,
     *       но за ним теперь другой файл, а {@code exists()} для него мог давать другой ответ.</li>
     * </ul>
     * Без второго пункта переопределение иконок ресурспаком применялось бы только после
     * перезахода в мир: в кэше остался бы результат проверки, сделанной со старым набором паков.
     */
    private static final Map<String, ResourceLocation> CACHE = new HashMap<>();

    private StageIcons() {
    }

    public static void clearCache() {
        CACHE.clear();
    }

    /**
     * Регистрирует сброс кэша на перезагрузке ресурсов.
     *
     * <p>Событие приходит по mod-шине один раз при создании {@link Minecraft}, сам слушатель
     * дальше дёргается на каждой перезагрузке ресурспаков.
     */
    @SubscribeEvent
    public static void registerReloadListener(RegisterClientReloadListenersEvent event) {
        event.registerReloadListener((ResourceManagerReloadListener) StageIcons::onResourceReload);
    }

    private static void onResourceReload(ResourceManager manager) {
        CACHE.clear();
    }

    /**
     * Расширение для одного эффекта. Возвращается из {@code DataEffect#initializeClient}.
     *
     * <p>Идентификатор передаётся <b>поставщиком</b>, а не строкой: конструктор {@code MobEffect}
     * вызывает {@code initializeClient} раньше, чем подкласс успевает заполнить свои поля, так что
     * читать идентификатор в этот момент нельзя. Поставщик дёргается только при отрисовке.
     */
    public static IClientMobEffectExtensions extension(Supplier<String> id) {
        return new Extension(id);
    }

    /**
     * Текстура для стадии или {@code null}, если ничего подходящего нет —
     * тогда остаётся ванильная отрисовка.
     */
    public static ResourceLocation iconFor(String id, int stage) {
        String key = id + '#' + stage;
        ResourceLocation cached = CACHE.get(key);
        if (cached != null || CACHE.containsKey(key)) {
            return cached;
        }
        ResourceLocation resolved = resolve(id, stage);
        CACHE.put(key, resolved);
        return resolved;
    }

    private static ResourceLocation resolve(String id, int stage) {
        StatePacket.Entry entry = ClientState.effect(id);
        if (entry == null) {
            return null;
        }
        List<String> perStage = entry.stageIcons();
        if (stage >= 0 && stage < perStage.size()) {
            String explicit = perStage.get(stage);
            if (explicit != null && !explicit.isBlank()) {
                ResourceLocation rl = parse(explicit);
                if (rl != null && exists(rl)) {
                    return rl;
                }
            }
        }
        // <id>_<номер стадии с единицы>.png рядом с основной иконкой
        ResourceLocation numbered = new ResourceLocation(EffectEngine.ID,
                "textures/mob_effect/" + id + "_" + (stage + 1) + ".png");
        if (exists(numbered)) {
            return numbered;
        }
        ResourceLocation common = parse(entry.icon());
        return common != null && exists(common) ? common : null;
    }

    private static ResourceLocation parse(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return new ResourceLocation(raw);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static boolean exists(ResourceLocation rl) {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.getResourceManager().getResource(rl).isPresent();
    }

    private record Extension(Supplier<String> id) implements IClientMobEffectExtensions {

        /** Идентификатор на момент отрисовки; {@code null} — эффект ещё не достроен. */
        private String resolveId() {
            return id == null ? null : id.get();
        }

        @Override
        public boolean renderInventoryIcon(MobEffectInstance instance,
                                           EffectRenderingInventoryScreen<?> screen,
                                           GuiGraphics graphics, int x, int y, int blitOffset) {
            String effectId = resolveId();
            if (effectId == null) {
                return false;
            }
            ResourceLocation icon = iconFor(effectId, instance.getAmplifier());
            if (icon == null) {
                return false;
            }
            // Ваниль (EffectRenderingInventoryScreen#renderIcons) отрисовывает спрайт в
            // (x, y + 7), причём горизонтальный отступ 6/7 px уже учтён вызывающей стороной.
            // Своё смещение по x добавлять нельзя — иконка уедет вправо.
            graphics.blit(icon, x, y + 7, 0, 0, 0, 18, 18, 18, 18);
            return true;
        }

        @Override
        public boolean renderGuiIcon(MobEffectInstance instance, Gui gui, GuiGraphics graphics,
                                     int x, int y, float z, float alpha) {
            String effectId = resolveId();
            if (effectId == null) {
                return false;
            }
            ResourceLocation icon = iconFor(effectId, instance.getAmplifier());
            if (icon == null) {
                return false;
            }
            // Ваниль (Gui#renderEffects) центрует спрайт 18x18 внутри рамки 24x24 сдвигом +3,+3.
            // alpha отвечает за мигание на последних 10 секундах — без него эффект пропадает.
            graphics.setColor(1.0F, 1.0F, 1.0F, alpha);
            graphics.blit(icon, x + 3, y + 3, 0, 0, 0, 18, 18, 18, 18);
            graphics.setColor(1.0F, 1.0F, 1.0F, 1.0F);
            return true;
        }
    }
}
