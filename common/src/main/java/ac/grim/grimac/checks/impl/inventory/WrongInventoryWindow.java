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
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindowButton;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientCloseWindow;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "WrongInventoryWindow", stableKey = "grim.inventory.wrong_window", description = "Interacted with an unopen window")
public class WrongInventoryWindow extends Check implements PreViaPacketReceiveListener {

    private static final int CLICK = 0;
    private static final int CLOSE = 1;
    private static final int BUTTON = 2;

    private static final Verbose V = Verbose.of("type=click, windowId={sint}")
            .or("type=close, windowId={sint}")
            .or("type=button, windowId={sint}");

    public WrongInventoryWindow(final GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.CLICK_WINDOW) {
            WrapperPlayClientClickWindow packet = new WrapperPlayClientClickWindow(event);
            int windowId = packet.getWindowId();

            if (couldHaveWindowOpen(windowId)) return;

            if (flag(V.write(verbose(), CLICK).sint(windowId)) && shouldModifyPackets()) {
                event.setCancelled(true);
                player.onPacketCancel();
                player.closeInventory();
            }
        } else if (event.getPacketType() == PacketType.Play.Client.CLOSE_WINDOW) {
            WrapperPlayClientCloseWindow packet = new WrapperPlayClientCloseWindow(event);
            int windowId = packet.getWindowId();

            if (couldHaveWindowOpen(windowId)) return;

            flag(V.write(verbose(), CLOSE).sint(windowId));
        } else if (event.getPacketType() == PacketType.Play.Client.CLICK_WINDOW_BUTTON) {
            WrapperPlayClientClickWindowButton packet = new WrapperPlayClientClickWindowButton(event);
            int windowId = packet.getWindowId();

            if (couldHaveWindowOpen(windowId)) return;

            if (flag(V.write(verbose(), BUTTON).sint(windowId)) && shouldModifyPackets()) {
                event.setCancelled(true);
                player.onPacketCancel();
                player.closeInventory();
            }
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
