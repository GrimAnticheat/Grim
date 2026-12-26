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
import it.unimi.dsi.fastutil.ints.IntIntImmutablePair;
import org.jetbrains.annotations.NotNull;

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

            CompensatedOpenWindow.Window window = player.openWindow.getWindow(wrapper.getWindowId());
            if (window == null) return;

            MenuType menuType = window.type() == null ? MenuType.UNKNOWN : window.type();

            // TODO
            boolean flag = switch (menuType) {
                case ENCHANTMENT -> button > 2 || button < 0;
                // this can technically false with bad click events
                // this should be fixable if we check the page content
                // TODO: fix
                case LECTERN -> {
                    if (button < 1 || button > 3 && button < 100) yield true;

                    if (button == 1) {
                        IntIntImmutablePair data = window.getData(0);
                        if (data == null) yield false;
                        yield Math.max(data.firstInt(), data.secondInt()) == 0;
                    }

                    if (button == 2) {
                        IntIntImmutablePair data = window.getData(0);
                        if (data == null) yield false;
                        yield Math.min(data.firstInt(), data.secondInt()) == -1; // TODO: replace with last page id (page number - 1)
                    }

                    yield false;
                }
                case LOOM, STONECUTTER -> false;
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
}
