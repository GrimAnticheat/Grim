package ac.grim.grimac.predictionengine;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class UncertaintyHandlerTest {
    @Test
    void hardCollisionLenienceCannotHideLargeMovementOffsets() {
        assertEquals(0.27, UncertaintyHandler.reduceOffsetForHardCollision(0.3, 0.03, true), 1e-12);
    }

    @Test
    void hardCollisionLenienceDoesNotCarryWithoutACollisionThisTick() {
        assertEquals(0.3, UncertaintyHandler.reduceOffsetForHardCollision(0.3, 0.03, false), 1e-12);
    }

    @Test
    void hardCollisionLenienceCannotMakeOffsetNegative() {
        assertEquals(0, UncertaintyHandler.reduceOffsetForHardCollision(0.01, 0.03, true), 1e-12);
    }
}
