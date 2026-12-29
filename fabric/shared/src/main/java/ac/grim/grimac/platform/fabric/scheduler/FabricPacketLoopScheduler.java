package ac.grim.grimac.platform.fabric.scheduler;

import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.platform.api.scheduler.BasicPacketLoopScheduler;
import ac.grim.grimac.platform.fabric.player.AbstractFabricPlatformPlayer;
import org.jetbrains.annotations.NotNull;

public class FabricPacketLoopScheduler extends BasicPacketLoopScheduler {

    @Override
    protected void injectIntoPacketLoop(@NotNull PlatformPlayer player, @NotNull PacketLoopTaskHandle handle) {
        AbstractFabricPlatformPlayer fabricPlayer = (AbstractFabricPlatformPlayer) player;

        fabricPlayer.injectTaskIntoPacketLoop(handle);
//
//        FabricServerPlayerHandle playerHandle = (FabricServerPlayerHandle) player.getNative();
//
//        playerHandle.injectTaskIntoPacketLoop(player, handle);
    }
}
