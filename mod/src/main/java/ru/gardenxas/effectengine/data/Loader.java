package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Stream;
import ru.gardenxas.effectengine.EffectEngine;

/**
 * Чтение data root {@code config/effectengine/}.
 *
 * <p>Отличие от CarryWeight: корень лежит в {@code config}, а не в {@code world/serverconfig}.
 * Причина в порядке загрузки Forge — эффекты должны попасть в реестр до того, как мир вообще
 * появится, поэтому серверный конфиг мира прочитать было бы уже поздно.
 */
public final class Loader {

    public static final String ROOT = "effectengine";
    /** Имя папки конфига до переименования мода — источник для однократного переноса. */
    private static final String LEGACY_ROOT = "combateffects";
    public static final int SCHEMA_VERSION = 1;


    private Loader() {
    }

    /**
     * Загрузка на старте мода. Никогда не бросает: если пак сломан, мод поднимается на пустых
     * данных и пишет ошибку в лог — упавший конструктор мода уронил бы весь сервер.
     */
    public static RuntimeData bootstrap(Path configDir) {
        try {
            ValidationReport report = new ValidationReport();
            RuntimeData data = load(configDir, report);
            for (String w : report.warnings()) {
                EffectEngine.LOG.warn("[data] {}", w);
            }
            for (String e : report.errors()) {
                EffectEngine.LOG.error("[data] {}", e);
            }
            return data;
        } catch (Exception e) {
            EffectEngine.LOG.error("Failed to read config/{}: {}. Starting with an empty pack.",
                    ROOT, e.toString());
            return RuntimeData.empty();
        }
    }

    /** Полная загрузка. Бросает при фатальной ошибке, чтобы вызывающий сохранил старый кэш. */
    public static RuntimeData load(Path configDir) throws Exception {
        ValidationReport report = new ValidationReport();
        RuntimeData data = load(configDir, report);
        if (!report.ok()) {
            throw new IOException("Data rejected: " + report.errors().size()
                    + " error(s). Run /effectengine validate for the full report.");
        }
        return data;
    }

    /** Загрузка с накоплением отчёта: ошибки не прерывают разбор остальных файлов. */
    public static RuntimeData load(Path configDir, ValidationReport report) throws Exception {
        Path root = configDir.resolve(ROOT);
        Files.createDirectories(root.resolve("effects"));
        Files.createDirectories(root.resolve("messages"));
        Files.createDirectories(root.resolve("examples"));
        // Раньше мод звался CombatEffects. Переносим настройки до раскладки шаблонов,
        // иначе поверх лягут дефолты и правки админа будут выглядеть потерянными.
        migrateLegacy(configDir, root, report);

        JsonObject meta = readOptional(root, "metadata.json", report);
        int schema = Json.integer(meta, "schemaVersion", SCHEMA_VERSION);
        if (schema > SCHEMA_VERSION) {
            report.warn("metadata.json: schemaVersion " + schema + " is newer than this mod supports ("
                    + SCHEMA_VERSION + "); unknown fields will be ignored");
        }
        report.schema(schema, Json.string(meta, "dataVersion", "unknown"));
        String locale = Json.string(meta, "defaultLocale", "ru_ru");
        String fallbackLocale = Json.string(meta, "fallbackLocale", "ru_ru");

        Map<String, EffectDef> effects = effects(root, report);
        writeAutoDamageTypes(root, effects, report);
        ArmorClasses armor = ArmorClasses.parse(readOptional(root, "armor_classes.json", report), report);
        WeaponClasses weapons = WeaponClasses.parse(readOptional(root, "weapon_classes.json", report), report);
        List<Trigger> triggers = triggers(root, effects, armor, weapons, report);
        List<WeaponRule> weaponRules = weaponRules(root, report);
        Map<String, String> messages = messages(root, locale, fallbackLocale, report);

        JsonObject hudJson = readOptional(root, "hud.json", report);
        RuntimeData.Hud hud = new RuntimeData.Hud(
                Json.bool(hudJson, "showStageNumerals", true),
                Json.bool(hudJson, "showTimer", true),
                Json.bool(hudJson, "overlaysEnabled", true),
                Json.number(hudJson, "overlayIntensity", 1.0),
                Json.bool(hudJson, "screenShake", true),
                Json.string(hudJson, "stageIndicator", "roman"));

        JsonObject setJson = readOptional(root, "settings.json", report);
        RuntimeData.Settings settings = new RuntimeData.Settings(
                Json.bool(setJson, "enabled", true),
                Json.bool(setJson, "pvpOnly", false),
                Json.bool(setJson, "affectMobs", true),
                Json.bool(setJson, "clearOnDeath", true),
                Json.bool(setJson, "pauseWhileDowned", true),
                Json.bool(setJson, "debugLog", false),
                Json.integer(setJson, "maxEffectsPerEntity", 16),
                Json.bool(setJson, "announceRegistryHash", true));

        return new RuntimeData(effects, List.copyOf(effects.keySet()), armor, weapons, triggers,
                weaponRules, messages, hud, settings,
                new RuntimeData.SchemaInfo(schema, Json.string(meta, "dataVersion", "unknown"),
                        locale, fallbackLocale));
    }

    /** Проверка без побочных эффектов: активный кэш не трогается. */
    public static ValidationReport validate(Path configDir) {
        ValidationReport report = new ValidationReport();
        try {
            load(configDir, report);
        } catch (Exception e) {
            report.error(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
        return report;
    }

    // ------------------------------------------------------------------ effects

    private static Map<String, EffectDef> effects(Path root, ValidationReport report) throws IOException {
        Map<String, EffectDef> out = new LinkedHashMap<>();
        // Откуда пришёл каждый id — чтобы в ошибке о дубликате назвать оба файла.
        Map<String, String> origin = new LinkedHashMap<>();
        List<Path> files = new ArrayList<>();
        // Два корня выборки: плоский effects/ (подпапки внутри — просто сортировка для
        // человека) и самодостаточные пакеты packs/<пак>/effects/ (пак несёт рядом свои
        // assets/ и data/, которые ConfigPacks монтирует как ресурс/датапак).
        // Обход вглубь: effects/combat/bleeding.json и effects/magic/bleeding.json различаются
        // папкой, но id обязан быть уникальным во всех паках — эффекты живут в одном общем
        // реестре игры.
        List<Path> scanRoots = new ArrayList<>();
        scanRoots.add(root.resolve("effects"));
        Path packs = root.resolve("packs");
        if (Files.isDirectory(packs)) {
            try (Stream<Path> s = Files.list(packs)) {
                s.filter(Files::isDirectory).sorted()
                        .forEach(p -> scanRoots.add(p.resolve("effects")));
            }
        }
        for (Path scanDir : scanRoots) {
            if (!Files.isDirectory(scanDir)) {
                continue;
            }
            try (Stream<Path> s = Files.walk(scanDir)) {
                s.filter(Files::isRegularFile)
                        .filter(p -> p.getFileName().toString().endsWith(".json"))
                        .filter(p -> !p.getFileName().toString().startsWith("_"))
                        .sorted()
                        .forEach(files::add);
            }
        }
        for (Path file : files) {
            // Путь относительно корня конфига — в отчётах видно, из какого пака файл.
            String fileName = root.relativize(file).toString().replace('\\', '/');
            try {
                EffectDef def = EffectDef.parse(Json.object(file), fileName, report);
                if (def == null) {
                    continue;
                }
                if (out.containsKey(def.id())) {
                    report.error(fileName + ": id \"" + def.id()
                            + "\" уже объявлен в " + origin.get(def.id())
                            + " — id должен быть уникальным во всех паках");
                    continue;
                }
                out.put(def.id(), def);
                origin.put(def.id(), fileName);
                report.source(fileName);
            } catch (Exception e) {
                report.error(fileName + ": " + e.getMessage());
            }
        }
        if (out.isEmpty()) {
            report.warn("no status effects declared — the jar ships no content by design. "
                    + "Install packs: drop a <pack> folder with effects/ into "
                    + "config/effectengine/packs/, or plain jsons into config/effectengine/effects/.");
        }
        report.stat("effects", out.size());
        // НЕ Map.copyOf: его порядок итерации перемешивается от JVM к JVM (соль хеша),
        // а от порядка эффектов зависят registry hash и порядок регистрации в реестре.
        // LinkedHashMap под unmodifiableMap сохраняет стабильный порядок файловой выборки.
        return java.util.Collections.unmodifiableMap(new LinkedHashMap<>(out));
    }

    // ------------------------------------------------------------------ auto damage types

    /**
     * Авто-заглушки типов урона в своём неймспейсе.
     *
     * <p>Jar контента не несёт, поэтому тип урона {@code effectengine:<x>}, упомянутый в
     * JSON-эффекте, обязан поставлять пакет ({@code packs/<пак>/data/}). Чтобы забытый или
     * ещё не доехавший пакет не превращал урон молча в generic, движок объявляет заглушку сам:
     * пишет {@code packs/_auto/data/...}, и эта папка монтируется
     * {@link ru.gardenxas.effectengine.service.ConfigPacks} как обычный пакет. Существующие
     * файлы не перезаписываются, автор может редактировать их как обычный пакет, а настоящее
     * объявление из любого другого пакета просто перекроет заглушку без конфликтов.
     */
    private static void writeAutoDamageTypes(Path root, Map<String, EffectDef> effects,
                                             ValidationReport report) {
        Set<String> ids = new TreeSet<>();
        for (EffectDef def : effects.values()) {
            for (EffectDef.Stage stage : def.stages()) {
                for (Behavior b : stage.behaviors()) {
                    if (b instanceof Behavior.PeriodicDamage pd) {
                        collectDamageType(ids, pd.damageType());
                    } else if (b instanceof Behavior.DamageImmunity di) {
                        di.damageTypes().forEach(t -> collectDamageType(ids, t));
                    } else if (b instanceof Behavior.VulnerabilityModifier vm) {
                        vm.damageTypes().forEach(t -> collectDamageType(ids, t));
                    } else if (b instanceof Behavior.DeathSave ds) {
                        ds.damageTypes().forEach(t -> collectDamageType(ids, t));
                    }
                }
            }
        }
        List<String> written = new ArrayList<>();
        for (String id : ids) {
            String path = id.substring(id.indexOf(':') + 1);
            if (!path.matches("[a-z0-9_./-]+")) {
                continue;
            }
            Path file = root.resolve("packs").resolve("_auto").resolve("data").resolve(ROOT)
                    .resolve("damage_type").resolve(path + ".json");
            if (Files.exists(file)) {
                continue;
            }
            try {
                Files.createDirectories(file.getParent());
                String messageId = "effectengine_" + path.replace('/', '.');
                Files.writeString(file, "{\"exhaustion\":0.0,\"message_id\":\"" + messageId
                        + "\",\"scaling\":\"never\"}\n", StandardCharsets.UTF_8);
                written.add(id);
            } catch (IOException e) {
                report.warn("packs/_auto: не удалось записать заглушку damage_type " + id + ": " + e);
            }
        }
        if (!written.isEmpty()) {
            report.warn("auto-declared placeholder damage type(s) в packs/_auto: " + written
                    + ". Объявите настоящий тип в data/ вашего пакета — он перекроет заглушку.");
        }
    }

    /** В коллекцию попадают только типы нашего неймспейса, кроме встроенного generic_effect. */
    private static void collectDamageType(Set<String> out, String raw) {
        String id = raw.contains(":") ? raw : ROOT + ":" + raw;
        id = id.toLowerCase(java.util.Locale.ROOT);
        if (id.startsWith(ROOT + ":") && !id.equals(ROOT + ":generic_effect")) {
            out.add(id);
        }
    }

    // ------------------------------------------------------------------ triggers

    private static List<Trigger> triggers(Path root, Map<String, EffectDef> effects, ArmorClasses armor,
                                          WeaponClasses weapons, ValidationReport report) throws IOException {
        Path file = root.resolve("triggers.json");
        if (!Files.exists(file)) {
            report.warn("triggers.json is missing — no effect will ever be applied");
            return List.of();
        }
        JsonObject o = Json.object(file);
        report.source("triggers.json");
        List<Trigger> out = new ArrayList<>();
        var arr = Json.array(o, "triggers");
        for (int i = 0; i < arr.size(); i++) {
            if (!arr.get(i).isJsonObject()) {
                report.warn("triggers.json[" + i + "]: not an object, skipped");
                continue;
            }
            Trigger t = Trigger.parse(arr.get(i).getAsJsonObject(), i, report);
            if (t == null) {
                continue;
            }
            out.add(resolve(t, effects, armor, weapons, report));
        }
        // Порядок применения детерминирован: сначала более приоритетные правила.
        out.sort((a, b) -> Integer.compare(b.priority(), a.priority()));
        report.stat("triggers", out.size());
        return List.copyOf(out);
    }

    // ------------------------------------------------------------------ weapon tuning

    /**
     * Точечные правки оружия из {@code weapon_tuning.json}. Файл опционален: без него движок
     * просто не меняет параметры оружия. Проверка «правило реально нашло предметы» возможна
     * только после загрузки реестра — она выполняется {@code WeaponTuningService}.
     */
    private static List<WeaponRule> weaponRules(Path root, ValidationReport report) throws IOException {
        Path file = root.resolve("weapon_tuning.json");
        if (!Files.exists(file)) {
            report.warn("weapon_tuning.json is missing — no weapon tuning rules will be applied");
            return List.of();
        }
        JsonObject o = Json.object(file);
        report.source("weapon_tuning.json");
        List<WeaponRule> out = new ArrayList<>();
        var arr = Json.array(o, "rules");
        for (int i = 0; i < arr.size(); i++) {
            if (!arr.get(i).isJsonObject()) {
                report.warn("weapon_tuning.json rules[" + i + "]: not an object, skipped");
                continue;
            }
            WeaponRule rule = WeaponRule.parse(arr.get(i).getAsJsonObject(), i, report);
            if (rule != null) {
                out.add(rule);
            }
        }
        report.stat("weapon_rules", out.size());
        return List.copyOf(out);
    }

    /** Сверяет ссылки триггера с объявлениями и разрешает имя стадии в индекс. */
    private static Trigger resolve(Trigger t, Map<String, EffectDef> effects, ArmorClasses armor,
                                   WeaponClasses weapons, ValidationReport report) {
        String path = "triggers.json[" + t.name() + "]";
        String local = local(t.effectId());
        EffectDef target = effects.get(local);
        if (target == null) {
            report.error(path + ": applies \"" + t.effectId() + "\" is not declared in effects/");
        } else if (t.stage() > target.maxStage()) {
            report.warn(path + ": stage " + t.stage() + " exceeds max stage " + target.maxStage()
                    + " of \"" + local + "\"");
        }

        if (!t.weaponClass().isEmpty() && !weapons.classes().containsKey(t.weaponClass())) {
            report.error(path + ": weaponClass \"" + t.weaponClass()
                    + "\" is not declared in weapon_classes.json");
        }
        for (String cls : t.chanceByArmor().keySet()) {
            if (!cls.equals(armor.noneClass()) && !armor.classes().containsKey(cls)) {
                report.warn(path + ": chanceByArmor mentions unknown armor class \"" + cls + "\"");
            }
        }

        Trigger.Conditions c = t.conditions();
        if (!c.requireEffect().isEmpty()) {
            EffectDef req = effects.get(local(c.requireEffect()));
            if (req == null) {
                report.error(path + ": conditions.targetHasEffect \"" + c.requireEffect()
                        + "\" is not declared in effects/");
            } else if (!c.requireStageName().isEmpty()) {
                int index = -1;
                for (int i = 0; i < req.stages().size(); i++) {
                    if (req.stages().get(i).name().equalsIgnoreCase(c.requireStageName())) {
                        index = i;
                        break;
                    }
                }
                if (index < 0) {
                    report.error(path + ": stage \"" + c.requireStageName() + "\" not found in \""
                            + local(c.requireEffect()) + "\"");
                } else {
                    return t.withConditions(c.withStage(index));
                }
            }
        }
        if (!c.forbidEffect().isEmpty() && !effects.containsKey(local(c.forbidEffect()))) {
            report.warn(path + ": conditions.targetLacksEffect \"" + c.forbidEffect() + "\" is not declared");
        }
        return t;
    }

    /** "effectengine:bleeding" -> "bleeding". */
    public static String local(String id) {
        int colon = id.indexOf(':');
        return colon < 0 ? id : id.substring(colon + 1);
    }

    /**
     * Есть ли файл с таким именем где-нибудь в дереве. Один и тот же эффект мог быть
     * переложен админом в другую папку пака: второй экземпляр дал бы дубликат id.
     */
    /**
     * Копия файла с заменой старого имени мода на новое.
     *
     * <p>Текстовые файлы ({@code .json}, {@code .txt}) переписываются: внутри лежат ссылки на
     * пространство имён — типы урона, пути иконок, ключи переводов. Простое копирование
     * оставило бы их указывать на несуществующий {@code combateffects}. Остальное копируется
     * байт в байт.
     */
    private static void copyRenamed(Path src, Path destination) throws IOException {
        String name = src.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        if (!name.endsWith(".json") && !name.endsWith(".txt")) {
            Files.copy(src, destination);
            return;
        }
        String text = Files.readString(src, StandardCharsets.UTF_8)
                .replace("CombatEffects", "EffectEngine")
                .replace(LEGACY_ROOT, ROOT);
        Files.writeString(destination, text, StandardCharsets.UTF_8);
    }

    private static boolean existsAnywhere(Path dir, String fileName) throws IOException {
        if (!Files.isDirectory(dir)) {
            return false;
        }
        try (var stream = Files.walk(dir)) {
            return stream.anyMatch(p -> Files.isRegularFile(p)
                    && p.getFileName().toString().equalsIgnoreCase(fileName));
        }
    }

    // ------------------------------------------------------------------ messages

    private static Map<String, String> messages(Path root, String locale, String fallbackLocale,
                                                ValidationReport report) throws IOException {
        Map<String, String> result = new HashMap<>();
        Path dir = root.resolve("messages");
        Path fallback = dir.resolve(fallbackLocale + ".json");
        if (Files.exists(fallback)) {
            result.putAll(flatten(Json.object(fallback)));
        }
        Path selected = dir.resolve(locale + ".json");
        if (Files.exists(selected)) {
            result.putAll(flatten(Json.object(selected)));
            report.source("messages/" + locale + ".json");
        } else if (Files.exists(fallback)) {
            report.warn("messages/" + locale + ".json is missing, using " + fallbackLocale);
            report.source("messages/" + fallbackLocale + ".json");
        } else {
            report.warn("no message file found; raw keys will be shown");
        }
        return Map.copyOf(result);
    }

    private static Map<String, String> flatten(JsonObject o) {
        Map<String, String> out = new HashMap<>();
        for (var e : o.entrySet()) {
            if (e.getValue().isJsonPrimitive()) {
                out.put(e.getKey(), e.getValue().getAsString());
            }
        }
        return out;
    }

    private static JsonObject readOptional(Path root, String name, ValidationReport report) {
        Path file = root.resolve(name);
        if (!Files.exists(file)) {
            report.warn(name + " is missing, using built-in defaults");
            return new JsonObject();
        }
        try {
            JsonObject o = Json.object(file);
            report.source(name);
            return o;
        } catch (Exception e) {
            report.error(name + ": " + e.getMessage());
            return new JsonObject();
        }
    }

    /**
     * Переносит конфиг предыдущего имени мода (config/combateffects/) в config/effectengine/.
     *
     * <p>Копируем, а не перемещаем: старая папка остаётся нетронутой как резервная копия
     * и на случай, что рядом ещё стоит старый jar. Уже существующие файлы не трогаем —
     * перенос выполняется один раз, повторный запуск ничего не перезапишет.
     */
    private static void migrateLegacy(Path configDir, Path root, ValidationReport report) {
        Path legacy = configDir.resolve(LEGACY_ROOT);
        if (!Files.isDirectory(legacy)) {
            return;
        }
        int copied = 0;
        try (Stream<Path> walk = Files.walk(legacy)) {
            List<Path> files = walk.filter(Files::isRegularFile).sorted().toList();
            for (Path src : files) {
                String rel = legacy.relativize(src).toString().replace('\\', '/');
                // Эффекты, лежавшие в корне effects/, переносим в пак effects/combat/:
                // это тот же боевой набор, что кладёт шаблон, и сразу видна раскладка паков.
                if (rel.startsWith("effects/") && rel.indexOf('/', "effects/".length()) < 0) {
                    rel = "effects/combat/" + rel.substring("effects/".length());
                }
                Path destination = root.resolve(rel);
                if (Files.exists(destination)) {
                    continue;
                }
                // Тот же файл мог быть уже разложен в другой папке пака —
                // второй экземпляр дал бы дубликат id.
                if (rel.startsWith("effects/")
                        && existsAnywhere(root.resolve("effects"), src.getFileName().toString())) {
                    continue;
                }
                Files.createDirectories(destination.getParent());
                copyRenamed(src, destination);
                copied++;
            }
        } catch (Exception e) {
            report.warn("не удалось перенести настройки из config/" + LEGACY_ROOT + ": " + e);
            return;
        }
        if (copied > 0) {
            EffectEngine.LOG.info("Перенесено {} файл(ов) настроек из config/{} в config/{}. "
                    + "Старая папка оставлена как резервная копия.", copied, LEGACY_ROOT, ROOT);
            report.warn("перенесено файлов из config/" + LEGACY_ROOT + ": " + copied
                    + " (старая папка оставлена как резервная копия)");
        }
    }

}
