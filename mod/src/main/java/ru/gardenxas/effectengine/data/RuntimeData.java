package ru.gardenxas.effectengine.data;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Неизменяемый снимок всего пака. Сервис держит ссылку на текущий экземпляр и подменяет её
 * целиком при перезагрузке, поэтому обработчики событий никогда не видят полу-обновлённые данные.
 */
public record RuntimeData(Map<String, EffectDef> effects, List<String> effectOrder,
                          ArmorClasses armor, WeaponClasses weapons, List<Trigger> triggers,
                          List<WeaponRule> weaponRules, Map<String, String> messages, Hud hud,
                          Settings settings, SchemaInfo schema) {

    /** Клиентское отображение. */
    public record Hud(boolean showStageNumerals, boolean showTimer, boolean overlaysEnabled,
                      double overlayIntensity, boolean screenShake, String stageIndicator) {
        public static Hud defaults() {
            return new Hud(true, true, true, 1.0, true, "roman");
        }
    }

    /** Глобальные переключатели поведения движка. */
    public record Settings(boolean enabled, boolean pvpOnly, boolean affectMobs, boolean clearOnDeath,
                           boolean pauseWhileDowned, boolean debugLog, int maxEffectsPerEntity,
                           boolean announceRegistryHash) {
        public static Settings defaults() {
            return new Settings(true, false, true, true, true, false, 16, true);
        }
    }

    public record SchemaInfo(int version, String dataVersion, String defaultLocale, String fallbackLocale) {
    }

    public EffectDef effect(String id) {
        return effects.get(id);
    }

    /** Локализованное сообщение из messages/<locale>.json, иначе сам ключ. */
    public String message(String key) {
        return messages.getOrDefault(key, key);
    }

    /**
     * Отпечаток набора зарегистрированных эффектов.
     *
     * <p>Реестр {@code MobEffect} строится из JSON, поэтому клиент и сервер обязаны иметь
     * одинаковый набор объявлений. Хеш даёт способ сверить их за секунду вместо разбора
     * невнятного «registry mismatch» при подключении.
     */
    public String registryHash() {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            for (String id : effectOrder) {
                EffectDef d = effects.get(id);
                md.update(id.getBytes(StandardCharsets.UTF_8));
                md.update((byte) d.stages().size());
            }
            byte[] h = md.digest();
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) {
                sb.append(String.format("%02x", h[i]));
            }
            return sb.toString();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /** Сводка для {@code /effectengine data}. */
    public String describe() {
        StringBuilder sb = new StringBuilder();
        sb.append("EffectEngine data\n");
        sb.append("  schema ").append(schema.version()).append(", dataVersion ").append(schema.dataVersion())
                .append(", locale ").append(schema.defaultLocale()).append('\n');
        sb.append("  registry hash ").append(registryHash())
                .append("  (must match between client and server)\n");
        sb.append("  effects (").append(effects.size()).append("):\n");
        for (String id : effectOrder) {
            EffectDef d = effects.get(id);
            sb.append("    - ").append(id).append("  stages=").append(d.stages().size())
                    .append(", policy=").append(d.reapply().policy().name().toLowerCase())
                    .append(", immunity=").append(d.immunity().afterExpireTicks()).append("t\n");
        }
        sb.append("  armor classes: ").append(String.join(", ", armor.order()))
                .append("  (policy ").append(armor.mixedPolicy().name().toLowerCase()).append(")\n");
        sb.append("  weapon classes: ").append(String.join(", ", weapons.order())).append('\n');
        sb.append("  triggers (").append(triggers.size()).append("):\n");
        for (Trigger t : triggers) {
            sb.append("    - ").append(t.name()).append("  ").append(t.event().name().toLowerCase())
                    .append(" [").append(t.weaponClass().isEmpty() ? "any" : t.weaponClass()).append("] -> ")
                    .append(t.effectId());
            if (!t.enabled()) {
                sb.append("  (disabled)");
            }
            sb.append('\n');
        }
        sb.append("  weapon rules (").append(weaponRules.size()).append("):\n");
        for (WeaponRule r : weaponRules) {
            sb.append("    - ").append(r.describe()).append('\n');
        }
        return sb.toString();
    }

    /** Пустой пак — страховка, если конфиг не читается вовсе. */
    public static RuntimeData empty() {
        return new RuntimeData(Map.of(), List.of(), ArmorClasses.parse(new com.google.gson.JsonObject(),
                new ValidationReport()), WeaponClasses.parse(new com.google.gson.JsonObject(),
                new ValidationReport()), List.of(), List.of(), Map.of(), Hud.defaults(), Settings.defaults(),
                new SchemaInfo(1, "empty", "ru_ru", "ru_ru"));
    }
}
