package ru.gardenxas.effectengine.net;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;
import ru.gardenxas.effectengine.data.Behavior;
import ru.gardenxas.effectengine.data.EffectDef;
import ru.gardenxas.effectengine.data.RuntimeData;

/**
 * Всё, что клиенту нужно для отрисовки: настройки HUD, тексты и по одной строке на эффект.
 *
 * <p>Логика на клиент не уезжает — только оформление. Сервер остаётся единственным источником
 * правды по урону и таймерам.
 */
public record StatePacket(RuntimeData.Hud hud, List<Entry> effects, Map<String, String> messages) {

    /** Отрисовочные данные одного эффекта. */
    public record Entry(String id, String nameKey, int color, String icon, int stages,
                        List<String> stageIcons, List<Overlay> overlays) {
    }

    /** Экранный оверлей стадии. */
    public record Overlay(int stage, String overlay, int color, double intensity, boolean pulse,
                          double shake) {
    }

    public static StatePacket of(RuntimeData data) {
        List<Entry> entries = new ArrayList<>();
        for (String id : data.effectOrder()) {
            EffectDef def = data.effect(id);
            if (def == null) {
                continue;
            }
            List<String> stageIcons = new ArrayList<>();
            for (EffectDef.Stage st : def.stages()) {
                stageIcons.add(st.icon());
            }
            List<Overlay> overlays = new ArrayList<>();
            for (int i = 0; i < def.stages().size(); i++) {
                for (Behavior b : def.stages().get(i).behaviors()) {
                    if (b instanceof Behavior.ScreenEffect se) {
                        overlays.add(new Overlay(i, se.overlay(),
                                ru.gardenxas.effectengine.data.Json.color(se.color(), def.color()),
                                se.intensity().evalConstant(), se.pulse(), se.shake()));
                    }
                }
            }
            entries.add(new Entry(id, def.nameKey(), def.color(), def.icon(), def.stages().size(),
                    List.copyOf(stageIcons), overlays));
        }
        return new StatePacket(data.hud(), entries, data.messages());
    }

    public static void encode(StatePacket p, FriendlyByteBuf buf) {
        buf.writeBoolean(p.hud.showStageNumerals());
        buf.writeBoolean(p.hud.showTimer());
        buf.writeBoolean(p.hud.overlaysEnabled());
        buf.writeDouble(p.hud.overlayIntensity());
        buf.writeBoolean(p.hud.screenShake());
        buf.writeUtf(p.hud.stageIndicator());

        buf.writeVarInt(p.effects.size());
        for (Entry e : p.effects) {
            buf.writeUtf(e.id());
            buf.writeUtf(e.nameKey());
            buf.writeInt(e.color());
            buf.writeUtf(e.icon());
            buf.writeVarInt(e.stages());
            buf.writeVarInt(e.stageIcons().size());
            for (String si : e.stageIcons()) {
                buf.writeUtf(si);
            }
            buf.writeVarInt(e.overlays().size());
            for (Overlay o : e.overlays()) {
                buf.writeVarInt(o.stage());
                buf.writeUtf(o.overlay());
                buf.writeInt(o.color());
                buf.writeDouble(o.intensity());
                buf.writeBoolean(o.pulse());
                buf.writeDouble(o.shake());
            }
        }

        buf.writeVarInt(p.messages.size());
        for (Map.Entry<String, String> m : p.messages.entrySet()) {
            buf.writeUtf(m.getKey());
            buf.writeUtf(m.getValue());
        }
    }

    public static StatePacket decode(FriendlyByteBuf buf) {
        RuntimeData.Hud hud = new RuntimeData.Hud(buf.readBoolean(), buf.readBoolean(),
                buf.readBoolean(), buf.readDouble(), buf.readBoolean(), buf.readUtf());

        int count = buf.readVarInt();
        List<Entry> effects = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            String id = buf.readUtf();
            String nameKey = buf.readUtf();
            int color = buf.readInt();
            String icon = buf.readUtf();
            int stages = buf.readVarInt();
            int stageIconCount = buf.readVarInt();
            List<String> stageIcons = new ArrayList<>(stageIconCount);
            for (int j = 0; j < stageIconCount; j++) {
                stageIcons.add(buf.readUtf());
            }
            int overlayCount = buf.readVarInt();
            List<Overlay> overlays = new ArrayList<>(overlayCount);
            for (int j = 0; j < overlayCount; j++) {
                overlays.add(new Overlay(buf.readVarInt(), buf.readUtf(), buf.readInt(),
                        buf.readDouble(), buf.readBoolean(), buf.readDouble()));
            }
            effects.add(new Entry(id, nameKey, color, icon, stages, List.copyOf(stageIcons),
                    List.copyOf(overlays)));
        }

        int messageCount = buf.readVarInt();
        Map<String, String> messages = new LinkedHashMap<>();
        for (int i = 0; i < messageCount; i++) {
            messages.put(buf.readUtf(), buf.readUtf());
        }
        return new StatePacket(hud, List.copyOf(effects), Map.copyOf(messages));
    }

    public static void handle(StatePacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                        net.minecraftforge.api.distmarker.Dist.CLIENT,
                        () -> () -> ru.gardenxas.effectengine.client.ClientState.accept(p)));
        ctx.get().setPacketHandled(true);
    }
}
