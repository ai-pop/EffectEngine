package ru.gardenxas.effectengine;

import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLPaths;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import ru.gardenxas.effectengine.data.Loader;
import ru.gardenxas.effectengine.data.RuntimeData;
import ru.gardenxas.effectengine.effect.ModEffects;
import ru.gardenxas.effectengine.net.Net;
import ru.gardenxas.effectengine.service.EffectService;
import ru.gardenxas.effectengine.service.WeaponTuningService;

/**
 * Точка входа. Порядок здесь принципиален и отличается от CarryWeight.
 *
 * <p>Набор статус-эффектов задаётся файлами {@code config/effectengine/effects/*.json}, а
 * {@link net.minecraft.world.effect.MobEffect} обязан попасть в реестр Forge до загрузки мира.
 * Поэтому данные читаются прямо в конструкторе мода — раньше, чем сработает событие регистрации.
 * Хранение в {@code world/serverconfig} (как в CarryWeight) сделало бы объявление эффектов
 * через JSON невозможным в принципе.
 *
 * <p>Следствие: набор объявленных эффектов входит в реестр и должен совпадать у клиента и
 * сервера. Хеш набора логируется при старте и доступен через {@code /effectengine data}.
 */
@Mod(EffectEngine.ID)
public final class EffectEngine {

    public static final String ID = "effectengine";
    public static final Logger LOG = LoggerFactory.getLogger("EffectEngine");

    public EffectEngine() {
        IEventBus bus = FMLJavaModLoadingContext.get().getModEventBus();

        // Ранняя загрузка: без неё нечего регистрировать.
        RuntimeData data = Loader.bootstrap(FMLPaths.CONFIGDIR.get());
        EffectService.INSTANCE.adopt(data);

        ModEffects.init(bus, data);
        Net.init();
        MinecraftForge.EVENT_BUS.register(EffectService.INSTANCE);
        // Правила оружия сервис читает из EffectService.data() по месту вызова —
        // reload подхватывается без отдельной склейки.
        MinecraftForge.EVENT_BUS.register(WeaponTuningService.INSTANCE);
        bus.addListener(ModEffects::onCommonSetup);

        LOG.info("EffectEngine loaded: {} effect(s), {} weapon rule(s), registry hash {}",
                data.effects().size(), data.weaponRules().size(), data.registryHash());
    }
}
