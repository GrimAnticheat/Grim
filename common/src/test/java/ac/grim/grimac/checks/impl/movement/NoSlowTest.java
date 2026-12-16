package ac.grim.grimac.checks.impl.movement;

import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NoSlowTest {
    private static final int SLOT = 4;

    @Test
    void alternatingAnomalousAndNormalPredictionsConfirmWithinOneUse() {
        NoSlow.PredictionEvidence evidence = new NoSlow.PredictionEvidence();

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertTrue(evidence.observe(true, false, false, InteractionHand.MAIN_HAND, SLOT));
    }

    @Test
    void cleanPredictionDoesNotCreateEvidence() {
        NoSlow.PredictionEvidence evidence = new NoSlow.PredictionEvidence();

        assertFalse(evidence.observe(true, false, false, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(true, false, false, InteractionHand.MAIN_HAND, SLOT));
    }

    @Test
    void evidenceDoesNotCrossUseEndSlotChangeOrHandChange() {
        NoSlow.PredictionEvidence evidence = new NoSlow.PredictionEvidence();

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(false, false, false, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(true, false, false, InteractionHand.MAIN_HAND, SLOT));

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(false, false, false, InteractionHand.MAIN_HAND, SLOT));

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(true, true, false, InteractionHand.MAIN_HAND, SLOT + 1));
        assertFalse(evidence.observe(true, false, false, InteractionHand.MAIN_HAND, SLOT + 1));

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertFalse(evidence.observe(true, false, false, InteractionHand.OFF_HAND, SLOT));
    }

    @Test
    void consecutiveAnomalousPredictionsStillConfirm() {
        NoSlow.PredictionEvidence evidence = new NoSlow.PredictionEvidence();

        assertFalse(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
        assertTrue(evidence.observe(true, false, true, InteractionHand.MAIN_HAND, SLOT));
    }
}
