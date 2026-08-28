package ru.gardenxas.effectengine.service;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.server.packs.repository.Pack;
import net.minecraft.server.packs.repository.PackSource;
import net.minecraftforge.event.AddPackFindersEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.loading.FMLPaths;
import net.minecraftforge.resource.PathPackResources;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.Loader;

/**
 * Монтирует конфиг-папку как ресурс/датапак — без неё add-on пакеты не были бы
 * самодостаточными: иконки эффектов и локализация это клиентские ресурсы, а типы урона
 * ({@code damage_type}) живут в датапак-реестре. Jar сам контента не несёт (это принцип:
 * движок пустой, эффекты — собственность автора сборки), поэтому пакет раскладывает всё
 * своё рядом с JSON-эффектами:
 *
 * <pre>
 * config/effectengine/packs/&lt;pack&gt;/
 *     effects/   — декларации эффектов (читает Loader)
 *     assets/    — текстуры и локализация (монтируется как клиентский ресурспак)
 *     data/      — damage_type и любые датапак-вещи (монтируется как серверный датапак)
 * </pre>
 *
 * <p>Дополнительно монтируется и сам корень {@code config/effectengine/}, если в нём есть
 * папка {@code assets/} или {@code data/}, — это «быстрый» режим для админа сервера без
 * оформления пакета. Каждой папке при старте пишется {@code pack.mcmeta}, если его нет.
 *
 * <p>Ограничения механизма: событие отстреливает один раз при построении репозитория паков —
 * клиентских ресурсов при запуске клиента, серверных данных при загрузке мира. Новый пакет
 * подхватывается после перезапуска, {@code /effectengine reload} его, естественно, не видит.
 * Текстуры пакета обязаны лежать и на клиенте: ресурсы по сети не синкаются.
 */
@Mod.EventBusSubscriber(modid = EffectEngine.ID, bus = Mod.EventBusSubscriber.Bus.MOD)
public final class ConfigPacks {

    private ConfigPacks() {
    }

    @SubscribeEvent
    public static void addPackFinders(AddPackFindersEvent event) {
        Path root = FMLPaths.CONFIGDIR.get().resolve(Loader.ROOT);
        List<Path> candidates = new ArrayList<>();
        if (hasPackContent(root)) {
            candidates.add(root);
        }
        Path packs = root.resolve("packs");
        if (Files.isDirectory(packs)) {
            try (var stream = Files.list(packs)) {
                stream.filter(Files::isDirectory).sorted()
                        .filter(ConfigPacks::hasPackContent)
                        .forEach(candidates::add);
            } catch (IOException e) {
                EffectEngine.LOG.warn("Не удалось перечислить пакеты в {}: {}", packs, e.toString());
            }
        }
        for (Path dir : candidates) {
            boolean isRoot = dir.equals(root);
            String title = isRoot ? "EffectEngine: config assets"
                    : "EffectEngine: pack " + dir.getFileName();
            try {
                ensurePackMeta(dir, title);
            } catch (IOException e) {
                EffectEngine.LOG.warn("Не удалось записать pack.mcmeta в {}: {}", dir, e.toString());
                continue;
            }
            String id = isRoot ? "effectengine_config"
                    : "effectengine_pack_" + sanitize(dir.getFileName().toString());
            Pack pack = Pack.readMetaAndCreate(id, Component.literal(title), true,
                    packId -> new PathPackResources(packId, true, dir),
                    event.getPackType(), Pack.Position.BOTTOM, PackSource.BUILT_IN);
            if (pack == null) {
                EffectEngine.LOG.warn("Пакет {} не смонтирован: не читается pack.mcmeta", dir);
                continue;
            }
            event.addRepositorySource(consumer -> consumer.accept(pack));
            EffectEngine.LOG.info("Конфиг-пакет смонтирован ({}): {}", event.getPackType(), dir);
        }
    }

    /** Пакет — это папка, в которой есть хотя бы assets/ или data/. */
    private static boolean hasPackContent(Path dir) {
        return Files.isDirectory(dir.resolve("assets")) || Files.isDirectory(dir.resolve("data"));
    }

    /** Имя папки → валидный id пакета: только [a-z0-9_], иначе /datapack list расстроится. */
    private static String sanitize(String name) {
        String cleaned = name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "_");
        return cleaned.isEmpty() ? "unnamed" : cleaned;
    }

    /** Пишет минимальный pack.mcmeta (1.20.1 = format 15), если автор пакета его не положил. */
    private static void ensurePackMeta(Path dir, String title) throws IOException {
        Path meta = dir.resolve("pack.mcmeta");
        if (Files.exists(meta)) {
            return;
        }
        String json = "{\"pack\":{\"description\":\"" + title + "\",\"pack_format\":15}}\n";
        Files.writeString(meta, json, StandardCharsets.UTF_8);
    }
}
