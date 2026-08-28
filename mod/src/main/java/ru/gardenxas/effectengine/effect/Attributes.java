package ru.gardenxas.effectengine.effect;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraftforge.registries.ForgeRegistries;
import ru.gardenxas.effectengine.data.Behavior;

/** Разрешение имён атрибутов из JSON и стабильные UUID для модификаторов. */
public final class Attributes {

    private Attributes() {
    }

    /**
     * Ищет атрибут по id. Принимает и короткую форму {@code "movement_speed"}, и полную
     * {@code "minecraft:generic.movement_speed"} — админам удобнее первая, моды пишут вторую.
     */
    public static Attribute find(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        String v = raw.trim().toLowerCase(java.util.Locale.ROOT);
        Attribute direct = byId(v);
        if (direct != null) {
            return direct;
        }
        if (!v.contains(":")) {
            for (String prefix : new String[]{"minecraft:generic.", "minecraft:player.", "minecraft:"}) {
                Attribute a = byId(prefix + v);
                if (a != null) {
                    return a;
                }
            }
        }
        return null;
    }

    private static Attribute byId(String id) {
        try {
            return ForgeRegistries.ATTRIBUTES.getValue(new ResourceLocation(id));
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Детерминированный UUID модификатора.
     *
     * <p>Он обязан быть стабильным между перезапусками: иначе модификатор, записанный в NBT
     * сущности при выключении сервера, уже не будет найден и снят — атрибут «залипнет» навсегда.
     * Поэтому UUID выводится из имени эффекта и атрибута, а не генерируется случайно.
     * Явный {@code "uuid"} в JSON перекрывает вычисленный.
     */
    public static UUID uuid(String effectId, Behavior.AttributeMod mod) {
        if (mod.uuid() != null && !mod.uuid().isBlank()) {
            try {
                return UUID.fromString(mod.uuid().trim());
            } catch (IllegalArgumentException ignored) {
                // некорректный uuid в конфиге — молча падаем на вычисленный
            }
        }
        return UUID.nameUUIDFromBytes(
                ("effectengine:" + effectId + ":" + mod.attribute()).getBytes(StandardCharsets.UTF_8));
    }

    /** UUID для стадийного модификатора: у каждой стадии свой, иначе они затрут друг друга. */
    public static UUID uuid(String effectId, Behavior.AttributeMod mod, int stage) {
        if (mod.uuid() != null && !mod.uuid().isBlank()) {
            return uuid(effectId, mod);
        }
        return UUID.nameUUIDFromBytes(
                ("effectengine:" + effectId + ":" + stage + ":" + mod.attribute())
                        .getBytes(StandardCharsets.UTF_8));
    }
}
