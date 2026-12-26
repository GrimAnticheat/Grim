package ac.grim.grimac.platform.fabric.mc1216.player;

import ac.grim.grimac.platform.fabric.GrimACFabricIntermediaryLoaderPlugin;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.PacketType;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jetbrains.annotations.NotNull;
import org.jspecify.annotations.NonNull;

public class Fabric1219PlatformPlayer extends Fabric1212PlatformPlayer {
    public Fabric1219PlatformPlayer(ServerPlayer player) {
        super(player);
    }

    @Override
    public void injectTaskIntoPacketLoop(@NotNull Runnable runnable) {
        MinecraftServer server = GrimACFabricIntermediaryLoaderPlugin.FABRIC_SERVER;
        if (server.packetProcessor().isSameThread()) {
            runnable.run();
            return;
        }

        server.packetProcessor().scheduleIfPossible(serverPlayer().connection, new Packet<>() {
            @SuppressWarnings("DataFlowIssue")
            @Override
            public @NonNull PacketType<? extends Packet<ServerGamePacketListenerImpl>> type() {
                return null; // doesn't matter
            }

            @Override
            public void handle(@NonNull ServerGamePacketListenerImpl listener) {
                runnable.run();
            }
        });
    }
}
