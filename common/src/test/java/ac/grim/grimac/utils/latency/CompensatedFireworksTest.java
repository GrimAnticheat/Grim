package ac.grim.grimac.utils.latency;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

class CompensatedFireworksTest {
    @Test
    void clearDiscardsAllTrackedFireworks() {
        CompensatedFireworks fireworks = new CompensatedFireworks(mock(GrimPlayer.class));
        fireworks.addNewFirework(1);
        fireworks.addNewFirework(2);

        fireworks.clear();

        assertEquals(0, fireworks.getMaxFireworksAppliedPossible());
        assertFalse(fireworks.hasFirework(1));
        assertFalse(fireworks.hasFirework(2));
    }

    @Test
    void clearDiscardsPendingRemovalsBeforeAnIdIsTrackedAgain() {
        CompensatedFireworks fireworks = new CompensatedFireworks(mock(GrimPlayer.class));
        PredictionComplete tick = new PredictionComplete(0, null, false);
        fireworks.addNewFirework(1);
        fireworks.removeFirework(1);

        fireworks.clear();
        fireworks.addNewFirework(1);
        fireworks.onPredictionComplete(tick);

        assertTrue(fireworks.hasFirework(1));

        fireworks.removeFirework(1);
        fireworks.onPredictionComplete(tick);

        assertFalse(fireworks.hasFirework(1));
    }
}
