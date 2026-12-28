package ac.grim.grimac.predictionengine;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.math.Vector3dm;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class EntityPushTest {
    private static double residual(EntityPush push, double x, double z) {
        Vector3dm target = new Vector3dm(x, 0, z);
        return Math.sqrt(push.closest(target, new Vector3dm(), new Vector3dm()).distanceSquared(target));
    }

    @Test
    void westContactAllowsEastPushButRejectsYawBoost() {
        EntityPush push = new EntityPush();
        SimpleCollisionBox player = new SimpleCollisionBox(-0.3, 0, -0.3, 0.3, 1.8, 0.3);
        push.add(player, new SimpleCollisionBox(-0.55, 0, -0.3, 0.05, 1.8, 0.3), 0.3, 0);
        double vanilla = 0.05F / 2;
        assertEquals(0, residual(push, vanilla, 0), 1e-12);
        assertEquals(0.04, residual(push, vanilla, 0.04), 1e-12);
        assertEquals(0.04, residual(push, -0.04, 0), 1e-12);
        assertEquals(0.08 - vanilla, residual(push, 0.08, 0), 1e-12);
    }

    @Test
    void vanillaGridFitsAcrossQuadrantsEvenWithPacketRounding() {
        for (int i = -10; i <= 10; i++) {
            for (int j = -10; j <= 10; j++) {
                double x = i / 20.0, z = j / 20.0;
                double distance = Math.max(Math.abs(x), Math.abs(z));
                if (distance == 0) continue;
                double root = Math.sqrt(distance);
                EntityPush push = new EntityPush();
                push.add(x - 0.0002, x + 0.0002, z - 0.0002, z + 0.0002);
                double dx = x / root * 0.05F, dz = z / root * 0.05F;
                assertEquals(0, residual(push, dx, dz), 1e-12);
                for (int yaw = 0; yaw < 360; yaw += 30) {
                    double angle = Math.toRadians(yaw);
                    assertTrue(residual(push, dx - 0.06 * Math.sin(angle), dz + 0.06 * Math.cos(angle)) > 0.009);
                }
            }
        }
    }

    @Test
    void diagonalComponentsCannotBeSpentIndependently() {
        EntityPush push = new EntityPush();
        push.add(0.25, 0.25, -0.25, -0.25);
        assertEquals(0, residual(push, 0.025, -0.025), 1e-12);
        assertTrue(residual(push, 0.025, 0) > 0.017);
        assertEquals(0, residual(push, 0, 0), 1e-12);
    }

    @Test
    void interpolationBoundsCoverVanillaAndPreserveKnownDirection() {
        EntityPush push = new EntityPush();
        push.add(0.15, 0.45, -0.02, 0.02);
        for (double x : new double[]{0.15, 0.3, 0.45}) {
            double scale = 0.05F / Math.sqrt(x);
            assertEquals(0, residual(push, x * scale, -0.02 * scale), 1e-12);
        }
        assertTrue(residual(push, 0, 0.04) > 0.037);
        assertEquals(0.03, residual(push, -0.03, 0), 1e-12);
    }

    @Test
    void deadZoneAndBroadPhaseAloneGrantNothing() {
        EntityPush push = new EntityPush();
        push.add(-0.009, 0.009, 0, 0);
        push.add(new SimpleCollisionBox(-0.3, 0, -0.3, 0.3, 1.8, 0.3),
                new SimpleCollisionBox(0.4, 0, -0.3, 1, 1.8, 0.3), 0.3, 0);
        assertTrue(push.isEmpty());
    }

    @Test
    void simultaneousContactsRespectFalloffAndOtherUncertainty() {
        EntityPush push = new EntityPush();
        push.add(-2, -2, 0, 0);
        push.add(0, 0, 0.25, 0.25);
        Vector3dm target = new Vector3dm(-0.06, 1, 0.035);
        Vector3dm result = push.closest(target, new Vector3dm(-0.01, 0, -0.01), new Vector3dm(0.01, 0.5, 0.01));
        assertEquals(-0.06, result.getX(), 1e-12);
        assertEquals(0.5, result.getY());
        assertEquals(0.035, result.getZ(), 1e-12);
        assertEquals(0.08 - 0.05F, residual(push, -0.08, 0), 1e-12);
    }
}
