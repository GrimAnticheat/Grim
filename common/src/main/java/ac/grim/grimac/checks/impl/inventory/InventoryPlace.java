package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.BlockPlaceCheck;
import ac.grim.grimac.checks.type.BlockPlaceListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;

@CheckData(name = "InventoryPlace", stableKey = "grim.inventory.place", description = "Placed a block while in an inventory", experimental = true)
public class InventoryPlace extends BlockPlaceCheck implements BlockPlaceListener {

    public InventoryPlace(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onBlockPlace(BlockPlace place) {
        if (player.openWindow.mustBeOpen() && flag() && shouldModifyPackets() && shouldCancel()) {
            place.resync();
            player.closeInventory();
        }
    }
}
