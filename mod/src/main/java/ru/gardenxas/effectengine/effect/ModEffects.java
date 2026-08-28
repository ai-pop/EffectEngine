package ru.gardenxas.effectengine.effect;

import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.world.effect.MobEffect;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegistryObject;
import ru.gardenxas.effectengine.EffectEngine;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.RuntimeData;

/**
 * Реестр статус-эффектов, наполняемый из JSON.
 *
 * <p>В CarryWeight эффекты перечислены константами в коде; здесь их набор известен только после
 * чтения {@code config/effectengine/effects/}, поэтому регистрация идёт циклом. Всё остальное
 * стандартно — {@link DeferredRegister}, отрабатывающий на mod event bus.
 *
 * <p>Реестр запечатывается после регистрации: {@code /effectengine reload} может изменить
 * балансовые числа, но не может добавить или убрать сам эффект — для этого нужен перезапуск.
 * Так набор записей реестра остаётся тем же, что был при рукопожатии с клиентом.
 */
public final class ModEffects {

    public static final DeferredRegister<MobEffect> EFFECTS =
            DeferredRegister.create(ForgeRegistries.MOB_EFFECTS, EffectEngine.ID);

    private static final Map<String, RegistryObject<MobEffect>> BY_ID = new LinkedHashMap<>();
    private static boolean sealed;

    private ModEffects() {
    }

    public static void init(IEventBus bus, RuntimeData data) {
        for (String id : data.effectOrder()) {
            EffectDef def = data.effect(id);
            BY_ID.put(id, EFFECTS.register(id, () -> new DataEffect(def)));
        }
        EFFECTS.register(bus);
        sealed = true;
    }

    public static void onCommonSetup(FMLCommonSetupEvent event) {
        EffectEngine.LOG.info("Registered {} data-driven effect(s): {}", BY_ID.size(), BY_ID.keySet());
    }

    /** {@code null}, если эффект не объявлен. */
    public static MobEffect get(String id) {
        RegistryObject<MobEffect> ro = BY_ID.get(id);
        return ro == null || !ro.isPresent() ? null : ro.get();
    }

    public static Map<String, RegistryObject<MobEffect>> all() {
        return Map.copyOf(BY_ID);
    }

    public static boolean isRegistered(String id) {
        return BY_ID.containsKey(id);
    }

    /**
     * Проверяет, что перезагруженный пак объявляет ровно те же эффекты.
     * Возвращает описание расхождения или {@code null}, если всё совпало.
     */
    public static String checkSameSet(RuntimeData data) {
        if (!sealed) {
            return null;
        }
        for (String id : data.effectOrder()) {
            if (!BY_ID.containsKey(id)) {
                return "effect \"" + id + "\" is new; adding effects requires a restart "
                        + "(the registry is already synced with connected clients)";
            }
        }
        for (String id : BY_ID.keySet()) {
            if (data.effect(id) == null) {
                return "effect \"" + id + "\" disappeared from effects/; removing effects requires "
                        + "a restart. It stays registered but will no longer be applied";
            }
        }
        return null;
    }
}
