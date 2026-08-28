package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import ru.gardenxas.effectengine.data.expr.Expr;

/**
 * Примитив поведения — единственное, что умеет ядро.
 *
 * <p>Эффект («кровотечение», «оглушение») не описан в коде: он собирается из этих кубиков в JSON.
 * Чтобы добавить новый вид эффекта, достаточно нового файла в {@code effects/}; Java трогать
 * не нужно, пока хватает существующих типов.
 */
public sealed interface Behavior {

    /** Периодический урон: раз в {@code intervalTicks} наносит {@code amount} единиц здоровья. */
    record PeriodicDamage(int intervalTicks, Expr amount, String damageType, boolean bypassArmor,
                          boolean bypassInvulnerability, boolean firstTickImmediate) implements Behavior {
    }

    /** Полная неподвижность. Камера и прочие действия управляются флагами. */
    record Immobilize(boolean allowCameraRotation, boolean allowAttack, boolean allowItemUse,
                      boolean cancelVelocity, boolean dismount) implements Behavior {
    }

    /** Модификатор атрибута на время действия эффекта. */
    record AttributeMod(String attribute, String operation, Expr amount, String uuid) implements Behavior {
    }

    /** Множитель входящего лечения: 0.7 = −30 %. */
    record HealModifier(Expr multiplier, List<String> sources, boolean affectAbsorption) implements Behavior {
    }

    /**
     * Запрет отдельных действий. В отличие от {@link Immobilize} не обездвиживает целиком:
     * можно, например, запретить только прыжок и спринт, оставив шаг.
     */
    record DenyAction(boolean jump, boolean sprint, boolean attack, boolean useItem, boolean mount,
                      boolean elytra, boolean swapHands, boolean drop) implements Behavior {
    }

    /** Партиклы на цели. */
    record Particles(String type, String color, int count, int intervalTicks, double spread) implements Behavior {
    }

    /** Звук при событии эффекта. */
    record Sound(String event, float volume, float pitch, String on) implements Behavior {
    }

    /** Клиентский экранный оверлей. */
    record ScreenEffect(String overlay, String color, Expr intensity, boolean pulse, double shake)
            implements Behavior {
    }

    /** Наложение другого эффекта (каскад). */
    record ApplyEffect(String id, double chance, int stage) implements Behavior {
    }

    /**
     * Периодическое лечение — обратная сторона {@link PeriodicDamage}.
     * Годится для регенерации, «второго дыхания», кровавой магии.
     */
    record PeriodicHeal(int intervalTicks, Expr amount, boolean firstTickImmediate) implements Behavior {
    }

    /**
     * Множитель ИСХОДЯЩЕГО урона носителя: 0.7 = бьёт на 30 % слабее.
     * {@code onlyMelee} ограничивает ослабление ближним боем.
     */
    record DamageModifier(Expr multiplier, boolean onlyMelee, boolean onlyRanged) implements Behavior {
    }

    /**
     * Множитель ВХОДЯЩЕГО урона: 1.25 = носитель получает на 25 % больше.
     * «Уязвимость», «пробитая броня».
     */
    record VulnerabilityModifier(Expr multiplier, List<String> damageTypes) implements Behavior {
    }

    /**
     * Кража здоровья атакующим при ударе по носителю ({@code reverse=false} —
     * наоборот, носитель лечится, когда бьёт сам).
     */
    record Lifesteal(Expr fraction, boolean reverse) implements Behavior {
    }

    /** Отталкивание/притягивание носителя: рывок, «крюк», взрывная волна. */
    record Knockback(Expr strength, Expr vertical, boolean awayFromAttacker) implements Behavior {
    }

    /**
     * Наложение ВАНИЛЬНОГО эффекта (или из любого другого мода) на время действия нашего.
     * Позволяет из JSON выдавать slowness, blindness, weakness и т.п., не описывая их у себя.
     */
    record VanillaEffect(String id, int amplifier, boolean showParticles) implements Behavior {
    }

    /** Поджог носителя на заданное время. */
    record Ignite(int seconds) implements Behavior {
    }

    /** Команда, выполняемая от имени сервера. Самый универсальный «люк наружу». */
    record RunCommand(String command, String on, double chance) implements Behavior {
    }

    /** Возврат части входящего урона атакующему («шипы», «зеркальный щит»). */
    record ReflectDamage(Expr fraction) implements Behavior {
    }

    /**
     * Полная отмена входящего урона по типам. Пустой список — иммунитет ко ВСЕМУ урону.
     * Идентификаторы реестра урона: {@code minecraft:in_fire}, {@code minecraft:fall} и т.д.
     */
    record DamageImmunity(List<String> damageTypes) implements Behavior {
    }

    /**
     * Бонус урона по цели ниже порога здоровья («добивание»). Вешается на АТАКУЮЩЕГО:
     * если у жертвы осталось меньше {@code belowFraction} от максимума HP,
     * исходящий урон умножается.
     */
    record ExecuteBonus(Expr multiplier, double belowFraction) implements Behavior {
    }

    /**
     * Щит-пул: поглощает входящий урон из запаса {@code capacity}. После
     * {@code rechargeDelayTicks} тиков без урона запас восстанавливается по
     * {@code rechargePerTick} за тик, не выше capacity. Пул живёт между стадиями
     * одного эффекта, но сгорает вместе с самим эффектом.
     */
    record ShieldPool(Expr capacity, int rechargeDelayTicks, Expr rechargePerTick) implements Behavior {
    }

    /**
     * Управление агрессией мобов. {@code mode="deter"} — мобы не выбирают носителя целью
     * («неприметность»); {@code mode="taunt"} — ближайшие мобы переключаются на носителя
     * (проверка раз в секунду, радиус 12 блоков).
     */
    record AggroControl(String mode) implements Behavior {
    }

    /**
     * Отмена смертельного удара раз в {@code cooldownTicks} («второе дыхание»).
     * Срабатывает, когда урон добил бы носителя: удар отменяется, здоровье ставится в
     * {@code healthLeft}. Не спасает от пустоты и /kill (Forge такие источники не пропускает
     * через событие). Кулдаун общий на сущность: два эффекта со death_save не дают
     * «двойное бессмертие».
     */
    record DeathSave(Expr healthLeft, int cooldownTicks, List<String> damageTypes) implements Behavior {
    }

    /**
     * {@code teleport_blink} — мгновенный перенос по направлению взгляда на {@code distance}
     * блоков. Луч останавливается о первый блок (сквозь стены не проскочить) и перенос
     * выполняется чуть не доходя до препятствия, чтобы сущность не застряла в стене.
     * Дистанционный урон падения обнуляется. Моментальный примитив: имеет смысл в onEnter/onExpire.
     */
    record TeleportBlink(double distance) implements Behavior {
    }

    /**
     * {@code leap} — мгновенный прыжок-рывок: {@code forward} по горизонтали в направлении
     * взгляда плюс {@code up} вверх. Моментальный примитив: имеет смысл в onEnter/onExpire.
     */
    record Leap(double forward, double up) implements Behavior {
    }

    /**
     * {@code spawn_entity} — призывает {@code count} сущностей рядом с носителем.
     * {@code nbt} — строка SNBT, применяется к сущности до спауна (позицию всё равно ставит
     * движок). {@code spread} — радиус случайного разброса по X/Z, 0 = точно в носителе.
     * Тип проверяется в рантайме: неизвестный id пишется в лог, примитив пропускается.
     */
    record SpawnEntity(String entityId, String nbt, int count, double spread, double offsetY)
            implements Behavior {
    }

    /**
     * {@code spawn_projectile} — выстреливает снаряд из глаз носителя по направлению взгляда.
     * Если тип не реализует {@code Projectile}, сущность просто появляется на месте глаз.
     */
    record SpawnProjectile(String entityId, String nbt, double speed, double inaccuracy)
            implements Behavior {
    }

    /**
     * {@code food_modifier} — прямые правки голода и насыщения раз в {@code intervalTicks}
     * ({@code food} в половинках ножек, знак любой; {@code saturation} — в единицах), плюс
     * ванильный слив через {@code exhaustion} за интервал. Для мобов молча ничего не делает:
     * голода у них нет.
     */
    record FoodModifier(int intervalTicks, int food, float saturation, float exhaustion)
            implements Behavior {
    }

    /**
     * {@code experience_modifier} — опыт носителя: {@code xp} очков (знак любой) раз в
     * {@code intervalTicks}; {@code orbMultiplier} — множитель подбираемых сфер опыта;
     * {@code killMultiplier} — множитель опыта, выпадающего с существ, убитых носителем
     * (0 = добыча без опыта). Множители нескольких активных эффектов перемножаются.
     * Только для игроков.
     */
    record ExperienceMod(int intervalTicks, int xp, Expr orbMultiplier, Expr killMultiplier)
            implements Behavior {
    }

    /**
     * {@code durability} — прочность предметов носителя раз в {@code intervalTicks}:
     * отрицательный {@code amount} ломает (через hurtAndBreak — уважает Unbreaking и
     * анимацию поломки), положительный чинит. {@code target}: main_hand, off_hand, hands,
     * armor, all.
     */
    record DurabilityModifier(String target, int intervalTicks, int amount) implements Behavior {
    }

    /**
     * {@code item_cooldown} — ставит ({@code cooldownTicks}) или снимает ({@code clear: true})
     * ванильный кулдаун предметов из {@code items}. Моментальный примитив: onEnter/onExpire.
     * Только для игроков.
     */
    record ItemCooldown(List<String> items, int ticks, boolean clear) implements Behavior {
    }

    /**
     * {@code title_text} — экранный текст носителя-игрока: {@code mode} = title | subtitle |
     * actionbar. В on_enter/on_expire срабатывает один раз; в общем списке behaviors
     * переотправляется каждые {@code intervalTicks} (actionbar-плашка на время эффекта).
     * {@code fadeIn}/{@code stay}/{@code fadeOut} в тиках — для title/subtitle.
     * Амперсанд-коды ({@code &6&l}) транслируются в §-формат.
     */
    record TitleText(String mode, String text, int fadeInTicks, int stayTicks, int fadeOutTicks,
                     int intervalTicks) implements Behavior {
    }

    /** {@code glow} — силуэт сущности сквозь стены на время стадии (сахар над ванильным glowing). */
    record Glow() implements Behavior {
    }

    /**
     * {@code particle_trail} — след частиц за носителем: {@code mode} = feet | body | eye,
     * {@code onlyMoving} — испускать только в движении (рывки, спринт-эффекты). Отличается от
     * {@code particles} тем, что мыслится не всплесками раз в N секунд, а дорожкой каждые
     * пару тиков, и умеет в движение.
     */
    record ParticleTrail(String type, String color, int count, int intervalTicks, double spread,
                         String mode, boolean onlyMoving) implements Behavior {
    }

    /**
     * {@code sound_loop} — звуковая петля на время стадии: переигрывается каждые
     * {@code intervalTicks} в позиции носителя. При спаде стадии носителю-игроку шлётся
     * stop-sound — петля замолкает сразу, а не доигрывает хвост. Длина дорожки движку
     * неизвестна, интервал подбирается автором под неё.
     */
    record SoundLoop(String event, float volume, float pitch, int intervalTicks)
            implements Behavior {
    }

    /** Тип поведения, как он пишется в JSON поле "type". */
    static String typeName(Behavior b) {
        // Java 17: сопоставление с образцом в switch ещё preview, поэтому цепочка instanceof.
        if (b instanceof PeriodicDamage) return "periodic_damage";
        if (b instanceof Immobilize) return "immobilize";
        if (b instanceof AttributeMod) return "attribute_modifier";
        if (b instanceof HealModifier) return "heal_modifier";
        if (b instanceof DenyAction) return "deny_action";
        if (b instanceof Particles) return "particles";
        if (b instanceof Sound) return "sound";
        if (b instanceof ScreenEffect) return "screen_effect";
        if (b instanceof ApplyEffect) return "apply_effect";
        if (b instanceof PeriodicHeal) return "periodic_heal";
        if (b instanceof DamageModifier) return "damage_modifier";
        if (b instanceof VulnerabilityModifier) return "vulnerability_modifier";
        if (b instanceof Lifesteal) return "lifesteal";
        if (b instanceof Knockback) return "knockback";
        if (b instanceof VanillaEffect) return "vanilla_effect";
        if (b instanceof Ignite) return "ignite";
        if (b instanceof RunCommand) return "run_command";
        if (b instanceof ReflectDamage) return "reflect_damage";
        if (b instanceof DamageImmunity) return "damage_immunity";
        if (b instanceof ExecuteBonus) return "execute_bonus";
        if (b instanceof ShieldPool) return "shield_pool";
        if (b instanceof AggroControl) return "aggro_control";
        if (b instanceof DeathSave) return "death_save";
        if (b instanceof TeleportBlink) return "teleport_blink";
        if (b instanceof Leap) return "leap";
        if (b instanceof SpawnEntity) return "spawn_entity";
        if (b instanceof SpawnProjectile) return "spawn_projectile";
        if (b instanceof FoodModifier) return "food_modifier";
        if (b instanceof ExperienceMod) return "experience_modifier";
        if (b instanceof DurabilityModifier) return "durability";
        if (b instanceof ItemCooldown) return "item_cooldown";
        if (b instanceof TitleText) return "title_text";
        if (b instanceof Glow) return "glow";
        if (b instanceof ParticleTrail) return "particle_trail";
        if (b instanceof SoundLoop) return "sound_loop";
        return "unknown";
    }

    /**
     * Разбор одного поведения. Неизвестный тип не роняет загрузку: он попадает в отчёт
     * предупреждением и пропускается, чтобы опечатка в одном файле не сносила весь пак.
     */
    static Behavior parse(JsonObject o, String path, ValidationReport report) {
        String type = Json.string(o, "type", "").toLowerCase(Locale.ROOT);
        switch (type) {
            case "periodic_damage":
                return new PeriodicDamage(
                        Json.ticks(o, "intervalTicks", "interval", 20, path, report),
                        Json.expr(o, "amount", 1.0, path + ".amount", report),
                        Json.string(o, "damageType", "effectengine:generic"),
                        Json.bool(o, "bypassArmor", true),
                        Json.bool(o, "bypassInvulnerability", true),
                        Json.bool(o, "firstTickImmediate", false));
            case "immobilize":
                return new Immobilize(
                        Json.bool(o, "allowCameraRotation", true),
                        Json.bool(o, "allowAttack", false),
                        Json.bool(o, "allowItemUse", false),
                        Json.bool(o, "cancelVelocity", true),
                        Json.bool(o, "dismount", false));
            case "attribute_modifier": {
                String attr = Json.string(o, "attribute", "");
                if (attr.isEmpty()) {
                    report.warn(path + ": attribute_modifier without \"attribute\", skipped");
                    return null;
                }
                return new AttributeMod(attr,
                        Json.string(o, "operation", "MULTIPLY_TOTAL").toUpperCase(Locale.ROOT),
                        Json.expr(o, "amount", 0.0, path + ".amount", report),
                        Json.string(o, "uuid", ""));
            }
            case "heal_modifier":
                return new HealModifier(
                        Json.expr(o, "multiplier", 1.0, path + ".multiplier", report),
                        Json.strings(o, "sources"),
                        Json.bool(o, "affectAbsorption", true));
            case "deny_action":
                return new DenyAction(
                        Json.bool(o, "jump", false), Json.bool(o, "sprint", false),
                        Json.bool(o, "attack", false), Json.bool(o, "useItem", false),
                        Json.bool(o, "mount", false), Json.bool(o, "elytra", false),
                        Json.bool(o, "swapHands", false), Json.bool(o, "drop", false));
            case "particles":
                // Ключ "type" уже занят дискриминатором поведения, поэтому сама частица
                // называется "particle". Старое написание particleType тоже принимается.
                return new Particles(
                        Json.string(o, "particle", Json.string(o, "particleType", "minecraft:dust")),
                        Json.string(o, "color", "#8B0000"),
                        Json.integer(o, "count", 4),
                        Json.ticks(o, "intervalTicks", "interval", 10, path, report),
                        Json.number(o, "spread", 0.2));
            case "sound":
                return new Sound(
                        Json.string(o, "event", "minecraft:entity.player.hurt"),
                        (float) Json.number(o, "volume", 0.7),
                        (float) Json.number(o, "pitch", 1.0),
                        Json.string(o, "on", "apply").toLowerCase(Locale.ROOT));
            case "screen_effect":
                return new ScreenEffect(
                        Json.string(o, "overlay", "vignette"),
                        Json.string(o, "color", "#8B0000"),
                        Json.expr(o, "intensity", 0.4, path + ".intensity", report),
                        Json.bool(o, "pulse", false),
                        Json.number(o, "shake", 0.0));
            case "apply_effect": {
                String id = Json.string(o, "id", "");
                if (id.isEmpty()) {
                    report.warn(path + ": apply_effect without \"id\", skipped");
                    return null;
                }
                return new ApplyEffect(id, Json.number(o, "chance", 1.0), Json.integer(o, "stage", 0));
            }
            case "periodic_heal":
                return new PeriodicHeal(
                        Json.ticks(o, "intervalTicks", "interval", 20, path, report),
                        Json.expr(o, "amount", 1.0, path + ".amount", report),
                        Json.bool(o, "firstTickImmediate", false));
            case "damage_modifier":
                return new DamageModifier(
                        Json.expr(o, "multiplier", 1.0, path + ".multiplier", report),
                        Json.bool(o, "onlyMelee", false),
                        Json.bool(o, "onlyRanged", false));
            case "vulnerability_modifier":
                return new VulnerabilityModifier(
                        Json.expr(o, "multiplier", 1.0, path + ".multiplier", report),
                        Json.strings(o, "damageTypes"));
            case "lifesteal":
                return new Lifesteal(
                        Json.expr(o, "fraction", 0.2, path + ".fraction", report),
                        Json.bool(o, "reverse", false));
            case "knockback":
                return new Knockback(
                        Json.expr(o, "strength", 0.4, path + ".strength", report),
                        Json.expr(o, "vertical", 0.1, path + ".vertical", report),
                        Json.bool(o, "awayFromAttacker", true));
            case "vanilla_effect": {
                String id = Json.string(o, "id", "");
                if (id.isEmpty()) {
                    report.warn(path + ": vanilla_effect without \"id\", skipped");
                    return null;
                }
                return new VanillaEffect(Json.qualify(id, "minecraft"),
                        Json.integer(o, "amplifier", 0),
                        Json.bool(o, "showParticles", false));
            }
            case "ignite":
                return new Ignite(Json.integer(o, "seconds", 3));
            case "run_command": {
                String cmd = Json.string(o, "command", "");
                if (cmd.isEmpty()) {
                    report.warn(path + ": run_command without \"command\", skipped");
                    return null;
                }
                return new RunCommand(cmd, Json.string(o, "on", "apply").toLowerCase(Locale.ROOT),
                        Json.number(o, "chance", 1.0));
            }
            case "reflect_damage":
                return new ReflectDamage(
                        Json.expr(o, "fraction", 0.1, path + ".fraction", report));
            case "damage_immunity":
                return new DamageImmunity(Json.strings(o, "damageTypes"));
            case "execute_bonus":
                return new ExecuteBonus(
                        Json.expr(o, "multiplier", 1.5, path + ".multiplier", report),
                        Json.number(o, "belowFraction", 0.3));
            case "shield_pool":
                return new ShieldPool(
                        Json.expr(o, "capacity", 10.0, path + ".capacity", report),
                        Json.ticks(o, "rechargeDelayTicks", "rechargeDelay", 100, path, report),
                        Json.expr(o, "rechargePerTick", 0.25, path + ".rechargePerTick", report));
            case "aggro_control": {
                String mode = Json.string(o, "mode", "deter").toLowerCase(Locale.ROOT);
                if (!List.of("deter", "taunt").contains(mode)) {
                    report.warn(path + ": unknown aggro_control mode \"" + mode + "\", using deter");
                    mode = "deter";
                }
                return new AggroControl(mode);
            }
            case "death_save": {
                int cooldown = Json.ticks(o, "cooldownTicks", "cooldown", 2400, path, report);
                if (cooldown <= 0) {
                    report.warn(path + ": death_save cooldown must be > 0, using 2400");
                    cooldown = 2400;
                }
                return new DeathSave(
                        Json.expr(o, "healthLeft", 1.0, path + ".healthLeft", report),
                        cooldown, Json.strings(o, "damageTypes"));
            }
            case "teleport_blink": {
                double distance = Json.number(o, "distance", 6.0);
                if (distance <= 0) {
                    report.warn(path + ": teleport_blink distance must be > 0, using 6");
                    distance = 6.0;
                }
                return new TeleportBlink(distance);
            }
            case "leap":
                return new Leap(Json.number(o, "forward", 1.2), Json.number(o, "up", 0.55));
            case "spawn_entity":
            case "spawn_projectile": {
                // Общая валидация: id сущности обязан быть namespace:path. Реестр на момент
                // чтения конфига ещё не собран, поэтому существование типа проверяется в рантайме.
                String entityId = Json.string(o, "entity", "").toLowerCase(Locale.ROOT);
                if (!entityId.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                    report.error(path + ": \"" + type + "\" requires \"entity\" as namespace:path id"
                            + " (e.g. minecraft:zombie), skipped");
                    return null;
                }
                String nbt = Json.string(o, "nbt", "");
                if ("spawn_entity".equals(type)) {
                    int count = Json.integer(o, "count", 1);
                    if (count <= 0) {
                        report.warn(path + ": spawn_entity count must be > 0, using 1");
                        count = 1;
                    }
                    return new SpawnEntity(entityId, nbt, count,
                            Json.number(o, "spread", 1.5), Json.number(o, "offsetY", 0.0));
                }
                return new SpawnProjectile(entityId, nbt,
                        Json.number(o, "speed", 1.5), Json.number(o, "inaccuracy", 1.0));
            }
            case "food_modifier": {
                int food = Json.integer(o, "food", 0);
                float saturation = (float) Json.number(o, "saturation", 0.0);
                float exhaustion = (float) Json.number(o, "exhaustion", 0.0);
                if (food == 0 && saturation == 0 && exhaustion == 0) {
                    report.warn(path + ": food_modifier is a no-op"
                            + " (food/saturation/exhaustion are all zero)");
                }
                return new FoodModifier(positiveInterval(o, 40, path, report),
                        food, saturation, exhaustion);
            }
            case "experience_modifier":
                return new ExperienceMod(positiveInterval(o, 100, path, report),
                        Json.integer(o, "xp", 0),
                        Json.expr(o, "orbMultiplier", 1.0, path + ".orbMultiplier", report),
                        Json.expr(o, "killMultiplier", 1.0, path + ".killMultiplier", report));
            case "durability": {
                String target = Json.string(o, "target", "all").toLowerCase(Locale.ROOT);
                if (!List.of("main_hand", "off_hand", "hands", "armor", "all").contains(target)) {
                    report.warn(path + ": durability target \"" + target + "\" unknown, using all");
                    target = "all";
                }
                int amount = Json.integer(o, "amount", -1);
                if (amount == 0) {
                    report.warn(path + ": durability is a no-op (amount = 0)");
                }
                return new DurabilityModifier(target, positiveInterval(o, 20, path, report), amount);
            }
            case "item_cooldown": {
                List<String> items = new ArrayList<>();
                for (String id : Json.strings(o, "items")) {
                    String low = id.toLowerCase(Locale.ROOT);
                    if (low.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                        items.add(low);
                    } else {
                        report.warn(path + ": item_cooldown: bad item id \"" + id + "\", dropped");
                    }
                }
                if (items.isEmpty()) {
                    report.error(path + ": item_cooldown requires non-empty \"items\" list"
                            + " of namespace:path ids, skipped");
                    return null;
                }
                boolean clear = Json.bool(o, "clear", false);
                int ticks = clear ? 0
                        : Math.max(1, Json.ticks(o, "cooldownTicks", "cooldown", 100, path, report));
                return new ItemCooldown(List.copyOf(items), ticks, clear);
            }
            case "title_text": {
                String mode = Json.string(o, "mode", "actionbar").toLowerCase(Locale.ROOT);
                if (!List.of("title", "subtitle", "actionbar").contains(mode)) {
                    report.warn(path + ": title_text mode \"" + mode + "\" unknown, using actionbar");
                    mode = "actionbar";
                }
                String text = Json.string(o, "text", "");
                if (text.isEmpty()) {
                    report.error(path + ": title_text requires non-empty \"text\", skipped");
                    return null;
                }
                return new TitleText(mode, text,
                        Json.integer(o, "fadeIn", 10), Json.integer(o, "stay", 70),
                        Json.integer(o, "fadeOut", 20), positiveInterval(o, 60, path, report));
            }
            case "glow":
                return new Glow();
            case "particle_trail": {
                String mode = Json.string(o, "mode", "feet").toLowerCase(Locale.ROOT);
                if (!List.of("feet", "body", "eye").contains(mode)) {
                    report.warn(path + ": particle_trail mode \"" + mode + "\" unknown, using feet");
                    mode = "feet";
                }
                return new ParticleTrail(
                        Json.string(o, "particle", Json.string(o, "type", "minecraft:dust")),
                        Json.string(o, "color", "#FFFFFF"),
                        Math.max(1, Json.integer(o, "count", 1)),
                        positiveInterval(o, 2, path, report),
                        Json.number(o, "spread", 0.15),
                        mode, Json.bool(o, "onlyMoving", false));
            }
            case "sound_loop": {
                String event = Json.string(o, "event", "").toLowerCase(Locale.ROOT);
                if (!event.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")) {
                    report.error(path + ": sound_loop requires \"event\" as namespace:path id, skipped");
                    return null;
                }
                return new SoundLoop(event, (float) Json.number(o, "volume", 1.0),
                        (float) Json.number(o, "pitch", 1.0),
                        positiveInterval(o, 60, path, report));
            }
            default:
                report.warn(path + ": unknown behavior type \"" + type + "\", skipped");
                return null;
        }
    }

    /** Общий разбор интервала с защитой от нуля: intervalTicks, interval_seconds, interval. */
    private static int positiveInterval(JsonObject o, int def, String path, ValidationReport report) {
        int interval = Json.ticks(o, "intervalTicks", "interval", def, path, report);
        if (interval <= 0) {
            report.warn(path + ": interval must be > 0, using " + def);
            interval = def;
        }
        return interval;
    }
}
