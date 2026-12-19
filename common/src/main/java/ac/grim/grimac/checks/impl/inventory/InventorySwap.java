package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerDigging;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "InventorySwap", stableKey = "grim.inventory.swap", description = "Swapping items with offhand without using click packets while in an inventory", experimental = true)
public class InventorySwap extends Check implements PreViaPacketReceiveListener {

    public InventorySwap(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.PLAYER_DIGGING) {
            DiggingAction action = new WrapperPlayClientPlayerDigging(event).getAction();
            // the client uses this packet outside of inventories,
            // but a window click packet inside inventories.
            if (action == DiggingAction.SWAP_ITEM_WITH_OFFHAND && player.openWindow.mustBeOpen()
                    && flag() && shouldModifyPackets()) {
                if (canCancel(action)) {
                    event.setCancelled(true);
                    player.onPacketCancel();
                }
                player.closeInventory();
            }
        }
    }
}
