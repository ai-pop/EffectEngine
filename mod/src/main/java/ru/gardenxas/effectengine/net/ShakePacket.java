package ru.gardenxas.effectengine.net;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

/**
 * Тряска экрана ({@code screen_effect.shake}).
 *
 * <p>Амплитуда — в градусах отклонения камеры на пике. Клиент сам гасит её к концу интервала,
 * поэтому сервер шлёт пакет редко: раз в несколько тиков, а не каждый кадр.
 *
 * @param amplitude    отклонение камеры в градусах; 0 гасит тряску
 * @param durationTicks сколько тиков трясти
 */
public record ShakePacket(double amplitude, int durationTicks) {

    public static void encode(ShakePacket p, FriendlyByteBuf buf) {
        buf.writeDouble(p.amplitude);
        buf.writeVarInt(p.durationTicks);
    }

    public static ShakePacket decode(FriendlyByteBuf buf) {
        return new ShakePacket(buf.readDouble(), buf.readVarInt());
    }

    public static void handle(ShakePacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                        net.minecraftforge.api.distmarker.Dist.CLIENT,
                        () -> () -> ru.gardenxas.effectengine.client.ClientState
                                .shake(p.amplitude, p.durationTicks)));
        ctx.get().setPacketHandled(true);
    }
}
