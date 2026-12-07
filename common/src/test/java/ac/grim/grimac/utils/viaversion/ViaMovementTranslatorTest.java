package ac.grim.grimac.utils.viaversion;

import com.github.retrooper.packetevents.protocol.vector.vecdelta.LinearVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.SteppedVecDelta;
import com.github.retrooper.packetevents.protocol.vector.vecdelta.VecDelta;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ViaMovementTranslatorTest {

    @Test
    void legacyToModernPropagatesTheTickOffset() {
        // the old code hardcoded every step to 3 ticks no matter the entity or timing
        VecDelta delta = ViaMovementTranslator.legacyToModern(new LinearVecDelta((short) 12, (short) -8, (short) 0), 2);
        SteppedVecDelta.DeltaStep step = ((SteppedVecDelta) delta).steps().get(0);
        assertEquals(2, step.ticks());
        assertEquals(12, step.dxRaw());
        assertEquals(-8, step.dyRaw());
        assertEquals(0, step.dzRaw());
    }

    @Test
    void unknownEntityOrFirstMoveDefaultsToOneTick() {
        // Via returns 1 when it has no previous movement time to compare against
        assertEquals(1, ViaMovementTranslator.estimateTickOffset(-1));
    }

    @Test
    void roundsToNearestTickCount() {
        // Mirrors Via's Math.max(1, (deltaMillis + 25) / 50)
        assertEquals(1, ViaMovementTranslator.estimateTickOffset(0));
        assertEquals(1, ViaMovementTranslator.estimateTickOffset(74));
        assertEquals(2, ViaMovementTranslator.estimateTickOffset(75));
        assertEquals(2, ViaMovementTranslator.estimateTickOffset(100)); // player update interval
        assertEquals(2, ViaMovementTranslator.estimateTickOffset(124));
        assertEquals(3, ViaMovementTranslator.estimateTickOffset(125));
        assertEquals(3, ViaMovementTranslator.estimateTickOffset(150)); // typical mob update interval
        assertEquals(4, ViaMovementTranslator.estimateTickOffset(200));
        assertEquals(5, ViaMovementTranslator.estimateTickOffset(250));
    }

    @Test
    void idleEntityResetsToOneTick() {
        // Anything past 250ms is a new movement burst, Via refuses to stretch the first step
        assertEquals(1, ViaMovementTranslator.estimateTickOffset(251));
        assertEquals(1, ViaMovementTranslator.estimateTickOffset(10_000));
    }
}
