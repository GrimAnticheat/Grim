package ac.grim.grimac.utils.data.interpolation;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.TrackedPosition;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import com.github.retrooper.packetevents.util.Vector3d;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;

class ShulkerInterpolationTest {
    private final TrackedPosition serverPosition = new TrackedPosition();
    private ShulkerInterpolation interpolation;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        PacketEntity entity = mock(PacketEntity.class);
        Field field = PacketEntity.class.getDeclaredField("trackedServerPosition");
        field.setAccessible(true);
        field.set(entity, serverPosition);
        serverPosition.setPos(new Vector3d(0.5, 0, 0.5));
        interpolation = new ShulkerInterpolation(entity, new SimpleCollisionBox(), false);
    }

    private void moveTo(int x) {
        serverPosition.setPos(new Vector3d(x + 0.5, 0, 0.5));
        interpolation.begin(null, false, true, x + 0.5, 0, 0.5, null, null, false, x);
    }

    private void assertBetween(double min, double max) {
        assertEquals(min + 0.5, interpolation.position().minX);
        assertEquals(max + 0.5, interpolation.position().maxX);
    }

    @Test
    void pushesOnceMoreFromItsOldPosition() {
        moveTo(1);
        interpolation.tick(true);
        assertBetween(0, 1);
        interpolation.confirm(1);
        assertBetween(0, 1);
        interpolation.tick(true);
        assertBetween(1, 1);
    }

    @Test
    void oldPositionsDoNotPileUp() {
        for (int i = 1; i < 20; i++) {
            moveTo(i);
            assertBetween(Math.max(0, i - 2), i);
            interpolation.tick(true);
            assertBetween(i - 1, i);
            interpolation.confirm(i);
        }
    }

    @Test
    void everyPositionSinceTheLastTickIsPossible() {
        for (int i = 1; i < 4; i++) {
            moveTo(i);
            interpolation.confirm(i);
        }
        assertBetween(0, 3);
        interpolation.tick(true);
        assertBetween(3, 3);
    }
}
