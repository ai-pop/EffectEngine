package ru.gardenxas.effectengine.net;

import java.util.function.Supplier;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraftforge.network.NetworkEvent;

/**
 * Запрет отдельных действий ({@code deny_action}).
 *
 * <p>В отличие от {@link ControlPacket} не обездвиживает: игрок ходит, но не может, например,
 * прыгать и спринтовать. Флаги едут одним байтом-битмаской — пакет уходит часто, а полезной
 * нагрузки в нём почти нет.
 *
 * @param durationTicks сколько тиков держать запрет; 0 снимает его досрочно
 */
public record DenyPacket(int durationTicks, boolean jump, boolean sprint, boolean attack,
                         boolean useItem, boolean mount, boolean elytra, boolean swapHands,
                         boolean drop) {

    public static void encode(DenyPacket p, FriendlyByteBuf buf) {
        buf.writeVarInt(p.durationTicks);
        int flags = (p.jump ? 1 : 0)
                | (p.sprint ? 1 << 1 : 0)
                | (p.attack ? 1 << 2 : 0)
                | (p.useItem ? 1 << 3 : 0)
                | (p.mount ? 1 << 4 : 0)
                | (p.elytra ? 1 << 5 : 0)
                | (p.swapHands ? 1 << 6 : 0)
                | (p.drop ? 1 << 7 : 0);
        buf.writeByte(flags);
    }

    public static DenyPacket decode(FriendlyByteBuf buf) {
        int duration = buf.readVarInt();
        int f = buf.readUnsignedByte();
        return new DenyPacket(duration, (f & 1) != 0, (f & 1 << 1) != 0, (f & 1 << 2) != 0,
                (f & 1 << 3) != 0, (f & 1 << 4) != 0, (f & 1 << 5) != 0, (f & 1 << 6) != 0,
                (f & 1 << 7) != 0);
    }

    public static void handle(DenyPacket p, Supplier<NetworkEvent.Context> ctx) {
        ctx.get().enqueueWork(() ->
                net.minecraftforge.fml.DistExecutor.unsafeRunWhenOn(
                        net.minecraftforge.api.distmarker.Dist.CLIENT,
                        () -> () -> ru.gardenxas.effectengine.client.ClientState.denyActions(p)));
        ctx.get().setPacketHandled(true);
    }
}
