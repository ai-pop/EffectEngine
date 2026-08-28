package ru.gardenxas.effectengine.data;

import com.google.gson.JsonObject;
import java.util.Set;

/**
 * Правило точечной настройки оружия из {@code weapon_tuning.json} (ТЗ «Оружие»).
 *
 * <p>Три независимых механики, всё data-driven, как и остальные подсистемы движка:
 * <ul>
 *   <li>{@code two_handed_bonus} — бонус атрибутов, пока вторая рука пуста (хват 1H/2H);</li>
 *   <li>{@code armor_penetration_set} — абсолютное переопределение пробития брони, зашитого
 *   в коде Epic Knights ({@code WeaponType.armorPiercing});</li>
 *   <li>{@code projectile_*} — бонусы снаряду (урон, отбрасывание, пробитие), помечаются
 *   на стреле в момент выстрела.</li>
 * </ul>
 *
 * <p>Привязка к предметам — тот же {@link Matcher}, что классифицирует оружие: точные id,
 * glob-паттерны {@code *}, список {@code exclude} (им выбиваются, например, ржавые версии).
 */
public record WeaponRule(String name, boolean enabled, Matcher matcher,
                         int armorPenetrationSet, Grip grip,
                         double projectileDamageBonus, int projectileKnockback,
                         int projectileArmorPenetration) {

    /** Бонус двуручного хвата. Применяется аддитивно, пока оффхэнд пуст. */
    public record Grip(double attackDamage, double attackSpeed) {
    }

    public boolean matches(String itemId) {
        return matcher.match(itemId, Set.of()) > 0;
    }

    public boolean hasProjectileTuning() {
        return projectileDamageBonus != 0 || projectileKnockback > 0 || projectileArmorPenetration > 0;
    }

    public static WeaponRule parse(JsonObject o, int index, ValidationReport report) {
        String name = Json.string(o, "name", "rule_" + index);
        String path = "weapon_tuning.json[" + name + "]";

        // Matcher читает items/patterns/namespaces/tags/exclude прямо из объекта правила.
        Matcher matcher = Matcher.parse(o);
        if (matcher.isEmpty()) {
            report.warn(path + ": ни items, ни patterns не заданы — правило ни к чему не привязано");
        }

        // -1 = «не трогать». Абсолютное значение, а не дельта: ТЗ формулирует «с 2% до 3%».
        int armorPen = Json.integer(o, "armorPenetrationSet", -1);
        if (armorPen > 100) {
            report.warn(path + ": armor_penetration_set " + armorPen + " > 100 — похоже на опечатку, "
                    + "пробитие задаётся целыми процентами (3 = 3%)");
        }

        Grip grip = null;
        JsonObject g = Json.child(o, "twoHandedBonus");
        if (g.size() > 0) {
            double dmg = Json.number(g, "attackDamage", 0.0);
            double spd = Json.number(g, "attackSpeed", 0.0);
            if (dmg == 0.0 && spd == 0.0) {
                report.warn(path + ": two_handed_bonus задан, но оба поля нулевые");
            }
            grip = new Grip(dmg, spd);
        }

        int knockback = Json.integer(o, "projectileKnockback", 0);
        if (knockback < 0) {
            report.warn(path + ": projectile_knockback < 0 — отрицательное отбрасывание не поддерживается, сброшено в 0");
            knockback = 0;
        }

        return new WeaponRule(name, Json.bool(o, "enabled", true), matcher,
                armorPen, grip,
                Json.number(o, "projectileDamageBonus", 0.0), knockback,
                Json.integer(o, "projectileArmorPenetration", 0));
    }

    /** Краткая строка для {@code /effectengine data} и логов. */
    public String describe() {
        StringBuilder sb = new StringBuilder(name).append(" [").append(matcher.describe()).append("]");
        if (armorPenetrationSet >= 0) {
            sb.append("  пробитие=").append(armorPenetrationSet).append('%');
        }
        if (grip != null) {
            sb.append("  хват: ").append(fmt(grip.attackDamage())).append(" урон, ")
                    .append(fmt(grip.attackSpeed())).append(" скорость");
        }
        if (projectileDamageBonus != 0) {
            sb.append("  снаряд: ").append(fmt(projectileDamageBonus)).append(" урон");
        }
        if (projectileKnockback > 0) {
            sb.append("  снаряд: отбрасывание ").append(projectileKnockback);
        }
        if (projectileArmorPenetration > 0) {
            sb.append("  снаряд: пробитие ").append(projectileArmorPenetration).append('%');
        }
        if (!enabled) {
            sb.append("  (выключено)");
        }
        return sb.toString();
    }

    private static String fmt(double v) {
        return String.format(java.util.Locale.ROOT, "%+.2f", v);
    }
}
