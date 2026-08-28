package ru.gardenxas.effectengine.net;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.network.NetworkRegistry;
import net.minecraftforge.network.PacketDistributor;
import net.minecraftforge.network.simple.SimpleChannel;
import ru.gardenxas.effectengine.EffectEngine;

/** Канал мода. Совместимость мягкая: ванильный клиент подключится, просто без оверлеев. */
public final class Net {

    private static final String VERSION = "1";

    public static final SimpleChannel CHANNEL = NetworkRegistry.newSimpleChannel(
            new ResourceLocation(EffectEngine.ID, "main"),
            () -> VERSION,
            VERSION::equals,
            VERSION::equals);

    private static int nextId;

    private Net() {
    }

    public static void init() {
        CHANNEL.messageBuilder(StatePacket.class, nextId++)
                .encoder(StatePacket::encode)
                .decoder(StatePacket::decode)
                .consumerMainThread(StatePacket::handle)
                .add();
        CHANNEL.messageBuilder(ControlPacket.class, nextId++)
                .encoder(ControlPacket::encode)
                .decoder(ControlPacket::decode)
                .consumerMainThread(ControlPacket::handle)
                .add();
        CHANNEL.messageBuilder(DenyPacket.class, nextId++)
                .encoder(DenyPacket::encode)
                .decoder(DenyPacket::decode)
                .consumerMainThread(DenyPacket::handle)
                .add();
        CHANNEL.messageBuilder(ShakePacket.class, nextId++)
                .encoder(ShakePacket::encode)
                .decoder(ShakePacket::decode)
                .consumerMainThread(ShakePacket::handle)
                .add();
    }

    /** Псевдоним {@link #sendTo} — читается естественнее на стороне сервиса. */
    public static void toPlayer(ServerPlayer player, Object packet) {
        sendTo(player, packet);
    }

    public static void sendTo(ServerPlayer player, Object packet) {
        CHANNEL.send(PacketDistributor.PLAYER.with(() -> player), packet);
    }
}
