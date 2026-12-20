package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.latency.CompensatedOpenWindow;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindow;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCloseWindow;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "WrongInventoryWindow", stableKey = "grim.inventory.wrong_window", description = "Clicked in an unopen window")
public class WrongInventoryWindow extends Check implements PreViaPacketReceiveListener {
    private static final Verbose V = Verbose.of("windowId={sint}, action=[click|close]");

    public WrongInventoryWindow(final GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.CLICK_WINDOW) {
            WrapperPlayClientClickWindow packet = new WrapperPlayClientClickWindow(event);
            int windowId = packet.getWindowId();

            if (couldHaveWindowOpen(windowId)) return;

            if (flag(V.write(verbose()).sint(windowId).bool(true)) && shouldModifyPackets()) {
                event.setCancelled(true);
                player.onPacketCancel();
                player.closeInventory();
            }
        } else if (event.getPacketType() == PacketType.Play.Client.CLOSE_WINDOW) {
            WrapperPlayClientCloseWindow packet = new WrapperPlayClientCloseWindow(event);
            int windowId = packet.getWindowId();

            if (couldHaveWindowOpen(windowId)) return;

            flag(V.write(verbose()).sint(windowId).bool(false));
        }
    }

    private boolean couldHaveWindowOpen(int windowId) {
        if (windowId == 0 && !player.openWindow.clientSendsOpenInventoryPacket && !player.openWindow.mustBeOpen()) {
            return true;
        }

        for (CompensatedOpenWindow.Window window : player.openWindow.getPossibilities()) {
            if (window != null && window.id() == windowId) return true;
        }

        return false;
    }
}
