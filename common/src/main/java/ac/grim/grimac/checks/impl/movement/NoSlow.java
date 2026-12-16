package ac.grim.grimac.checks.impl.movement;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "NoSlow", stableKey = "grim.movement.noslow", description = "Was not slowed while using an item", setback = 5)
public class NoSlow extends Check implements PostPredictionListener {
    // The player sends that they switched items the next tick if they switch from an item that can be used
    // to another item that can be used.  What the fuck Mojang.  Affects 1.8 (and most likely 1.7) clients.
    public boolean didSlotChangeLastTick = false;
    private double offsetToFlag;
    private double bestOffset = 1;
    private boolean hasPredictionAnalysis;
    private final PredictionEvidence evidence = new PredictionEvidence();

    public NoSlow(GrimPlayer player) {
        super(player);
    }

    @Override
    public void onPredictionComplete(final PredictionComplete predictionComplete) {
        boolean eligible = predictionComplete.isChecked()
                && hasPredictionAnalysis
                && player.packetStateData.isSlowedByUsingItem();
        boolean anomalous = bestOffset > offsetToFlag;
        InteractionHand hand = player.packetStateData.itemInUseHand;
        int slot = hand == InteractionHand.MAIN_HAND
                ? player.packetStateData.getSlowedByUsingItemSlot()
                : Integer.MIN_VALUE;

        if (evidence.observe(eligible, didSlotChangeLastTick, anomalous, hand, slot)) {
            flagWithSetback();
        } else if (eligible && !anomalous) {
            reward();
        }

        didSlotChangeLastTick = false;
        bestOffset = 1;
        hasPredictionAnalysis = false;
    }

    public void handlePredictionAnalysis(double offset) {
        hasPredictionAnalysis = true;
        bestOffset = Math.min(bestOffset, offset);
    }

    static final class PredictionEvidence {
        private boolean pending;
        private InteractionHand hand;
        private int slot;

        boolean observe(
                boolean eligible,
                boolean slotChanged,
                boolean anomalous,
                InteractionHand currentHand,
                int currentSlot
        ) {
            if (!eligible || slotChanged) {
                clear();
                return false;
            }

            boolean confirmsPending = pending && hand == currentHand && slot == currentSlot;
            pending = anomalous;
            if (pending) {
                hand = currentHand;
                slot = currentSlot;
            } else {
                clear();
            }
            return confirmsPending;
        }

        private void clear() {
            pending = false;
            hand = null;
            slot = Integer.MIN_VALUE;
        }
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        offsetToFlag = config.getDoubleElse(getConfigName() + ".threshold", 0.001);
    }
}
