package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

@CheckData(name = "InventoryMoveClose", stableKey = "grim.multiactions.inventory_close_while_moving", description = "Closed inventory while moving")
public class InventoryMoveClose extends Check implements PacketReceiveListener {

    private static final Verbose V = Verbose.of("sprinting={bool}, sneaking={bool}, input={bool}");

    public InventoryMoveClose(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.CLOSE_WINDOW) return;
        if (player.serverOpenedInventoryThisTick) return;

        boolean sprinting = InventoryMoveClick.isVerboseSprinting(player);
        boolean sneaking = InventoryMoveClick.isVerboseSneaking(player);
        boolean input = InventoryMoveClick.isVerboseInput(player);
        if (!sprinting && !sneaking && !input) return;

        // The client force-closes the inventory while inside a nether portal, sending this close
        // window packet even while moving. This only happens on 1.12.2 and newer clients.
        if (player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_12_2) && player.intersectedWithNetherPortal) return;

        // Don't cancel this packet, because it won't do anything except for making chests
        // look like they are still open (desynced),
        // and it can cause incompatibility issues with plugins
        flag(V.write(verbose()).bool(sprinting).bool(sneaking).bool(input));
    }
}
