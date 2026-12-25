package ac.grim.grimac.checks.impl.packetorder;

import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;

import java.util.ArrayDeque;

@CheckData(name = "PostActionSlot", stableKey = "grim.packetorder.post_action_slot", description = "Changed held item slot after attacking or using an item in the same tick")
public class PostActionSlot extends Check implements PacketReceiveListener, PostPredictionListener {
    private static final Verbose V = Verbose.of("attacking={bool}, using={bool}");

    private final ArrayDeque<FlagData> flags = new ArrayDeque<>();
    private boolean setback;

    public PostActionSlot(final GrimPlayer player) {
        super(player);
    }

    public boolean ownsSlotChange() {
        return isEnabled() && !isExemptPermission()
                && (player.packetOrderProcessor.isAttackingOrStabbing() || player.packetOrderProcessor.isRightClicking());
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getPacketType() != PacketType.Play.Client.HELD_ITEM_CHANGE || !ownsSlotChange()) return;

        boolean attacking = player.packetOrderProcessor.isAttackingOrStabbing();
        boolean using = player.packetOrderProcessor.isRightClicking();
        if (player.canSkipTicks()) {
            flags.add(new FlagData(attacking, using));
        } else if (!flag(V.write(verbose()).bool(attacking).bool(using))) {
            return;
        }

        if (player.packetOrderProcessor.isUsing()) {
            setback = true;
        }
    }

    @Override
    public void onPredictionComplete(PredictionComplete predictionComplete) {
        boolean shouldSetback = setback;
        if (player.canSkipTicks()) {
            boolean flagged = false;
            if (player.isTickingReliablyFor(3)) {
                for (FlagData data : flags) {
                    flagged |= flag(V.write(verbose()).bool(data.attacking()).bool(data.using()));
                }
            }
            flags.clear();
            shouldSetback &= flagged;
        }

        setback = false;
        if (shouldSetback) {
            setbackIfAboveSetbackVL();
        }
    }

    private record FlagData(boolean attacking, boolean using) {}
}
