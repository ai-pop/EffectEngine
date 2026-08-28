package ru.gardenxas.effectengine.effect;

import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectCategory;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import ru.gardenxas.effectengine.data.Behavior;
import ru.gardenxas.effectengine.data.EffectDef;

/**
 * {@link MobEffect}, целиком описанный данными.
 *
 * <p>Класс не знает, что именно он изображает — кровотечение, оглушение или что-то, придуманное
 * админом завтра. Вся конкретика приходит из {@link EffectDef}.
 *
 * <p>Тиковая логика умышленно вынесена в {@code EffectRuntime}: {@code applyEffectTick} привязан
 * к формуле {@code duration % n == 0}, которая зависит от amplifier и плохо ложится на
 * произвольные интервалы из JSON. Свой тик даёт точный контроль и одинаковое поведение
 * для игроков и мобов.
 */
public final class DataEffect extends MobEffect {

    private final EffectDef def;

    public DataEffect(EffectDef def) {
        super(category(def), def.color() & 0x00FFFFFF);
        this.def = def;
        registerAttributes(def);
    }

    private static MobEffectCategory category(EffectDef def) {
        return switch (def.category()) {
            case "beneficial" -> MobEffectCategory.BENEFICIAL;
            case "neutral" -> MobEffectCategory.NEUTRAL;
            default -> MobEffectCategory.HARMFUL;
        };
    }

    /**
     * Атрибутные модификаторы регистрируются на нулевой стадии.
     *
     * <p>Ванильный механизм умеет масштабировать значение по amplifier, но только линейно
     * ({@code amount * (amplifier + 1)}), чего для произвольных стадий из JSON мало. Поэтому
     * стадийные атрибуты применяет {@code EffectRuntime} вручную, а сюда попадает только то,
     * что одинаково на всех стадиях.
     */
    private void registerAttributes(EffectDef def) {
        EffectDef.Stage first = def.stage(0);
        if (first == null) {
            return;
        }
        boolean sameOnAllStages = def.stages().size() == 1;
        if (!sameOnAllStages) {
            return;
        }
        for (Behavior b : first.behaviors()) {
            if (b instanceof Behavior.AttributeMod mod) {
                net.minecraft.world.entity.ai.attributes.Attribute attribute = Attributes.find(mod.attribute());
                if (attribute == null) {
                    continue;
                }
                // MobEffect принимает UUID строкой, а не объектом.
                addAttributeModifier(attribute, Attributes.uuid(def.id(), mod).toString(),
                        mod.amount().evalConstant(), operation(mod.operation()));
            }
        }
    }

    public static AttributeModifier.Operation operation(String raw) {
        return switch (raw) {
            case "ADDITION", "ADD" -> AttributeModifier.Operation.ADDITION;
            case "MULTIPLY_BASE" -> AttributeModifier.Operation.MULTIPLY_BASE;
            default -> AttributeModifier.Operation.MULTIPLY_TOTAL;
        };
    }

    public EffectDef def() {
        return def;
    }

    /**
     * Клиентское расширение: своя иконка на каждую стадию.
     *
     * <p>{@code DistExecutor} обязателен — {@code StageIcons} тянет за собой классы клиента,
     * которых на выделенном сервере нет. Прямая ссылка уронила бы его при загрузке.
     */
    @Override
    public void initializeClient(java.util.function.Consumer<
            net.minecraftforge.client.extensions.common.IClientMobEffectExtensions> consumer) {
        net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                net.minecraftforge.api.distmarker.Dist.CLIENT,
                () -> () -> consumer.accept(
                        ru.gardenxas.effectengine.client.StageIcons.extension(this::idOrNull)));
    }

    /**
     * Идентификатор эффекта или {@code null}, если объект ещё не достроен.
     *
     * <p>Нужен исключительно для {@link #initializeClient}: конструктор {@link MobEffect} зовёт
     * {@code initClient()} до того, как выполнится тело нашего конструктора, поэтому в тот момент
     * {@link #def} равен {@code null}. Расширение обязано брать идентификатор лениво — в момент
     * отрисовки, когда поле давно проставлено. Проверка на {@code null} остаётся страховкой:
     * если кто-то всё же дёрнет геттер слишком рано, будет тихий отказ от своей иконки,
     * а не падение регистрации со сносом чужих модов.
     */
    private String idOrNull() {
        return def == null ? null : def.id();
    }

    /** Тик обслуживается {@code EffectRuntime}, ванильный отключён. */
    @Override
    public boolean isDurationEffectTick(int duration, int amplifier) {
        return false;
    }

    @Override
    public void applyEffectTick(LivingEntity entity, int amplifier) {
        // намеренно пусто
    }
}
