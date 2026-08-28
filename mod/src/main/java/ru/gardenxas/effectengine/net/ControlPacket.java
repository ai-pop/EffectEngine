package ru.gardenxas.effectengine.net;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

/**
 * Блокировка управления на время оглушения.
 *
 * <p>Сервер обнуляет скорость, но без клиентской половины игрока всё равно «тянет» вперёд:
 * клиент предсказывает движение сам и шлёт свою позицию. Пакет гасит ввод локально, оставляя
 * камеру свободной — как требует ТЗ.
 *
 * @param durationTicks сколько тиков держать блокировку; 0 снимает её досрочно
 */
public record ControlPacket(int durationTicks, boolean allowCamera, boolean allowAttack,
                            boolean allowItemUse) {

    public static void encode(ControlPacket p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.durationTicks);
        buf.writeBoolean(p.allowCamera);
        buf.writeBoolean(p.allowAttack);
        buf.writeBoolean(p.allowItemUse);
    }

    public static ControlPacket decode(FriendlyByteBuf buf) {
        return new ControlPacket(buf.readVarInt(), buf.readBoolean(), buf.readBoolean(),
                buf.readBoolean());
    }

    public static void handle(ControlPacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                        net.minecraftforge.api.distmarker.Dist.CLIENT,
                        () -> () -> ru.gardenxas.effectengine.client.ClientState.lockControls(p)));
        ctx.get().setPacketHandled(true);
    }
}
