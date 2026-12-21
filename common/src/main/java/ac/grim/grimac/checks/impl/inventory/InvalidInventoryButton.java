package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.PreViaPacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.inventory.inventory.MenuType;
import ac.grim.grimac.utils.latency.CompensatedOpenWindow;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientClickWindowButton;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

@CheckData(name = "InvalidInventoryButton", stableKey = "grim.badpackets.invalid_button", description = "Invalid click window button packet", experimental = true)
public class InvalidInventoryButton extends Check implements PreViaPacketReceiveListener {

    private static final Verbose V = Verbose.of("button={sint}, container={menutype_lower}");

    public InvalidInventoryButton(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPreViaPacketReceive(@NotNull PacketReceiveEvent event) {
        if (event.getPacketType() == PacketType.Play.Client.CLICK_WINDOW_BUTTON) {
            WrapperPlayClientClickWindowButton wrapper = new WrapperPlayClientClickWindowButton(event);
            int button = wrapper.getButtonId();

            CompensatedOpenWindow.Window window = getWindow(wrapper.getWindowId());
            if (window == null) return;

            MenuType menuType = window.type() == null ? MenuType.UNKNOWN : window.type();

            // TODO
            boolean flag = switch (menuType) {
                case ENCHANTMENT -> button > 2 || button < 0;
                case LECTERN, LOOM, STONECUTTER -> false;
                default -> true;
            };

            if (flag) {
                if (flag(V.write(verbose()).sint(button).uint(VerboseCodecs.enumId(menuType)))
                        && shouldModifyPackets()) {
                    event.setCancelled(true);
                    player.onPacketCancel();
                }
            }
        }
    }

    private CompensatedOpenWindow.@Nullable Window getWindow(int windowId) {
        for (CompensatedOpenWindow.Window window : player.openWindow.getPossibilities()) {
            if (window != null && window.id() == windowId) return window;
        }

        return null;
    }
}
