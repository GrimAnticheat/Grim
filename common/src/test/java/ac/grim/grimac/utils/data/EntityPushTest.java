package ac.grim.grimac.utils.data;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.packetentity.PacketEntity;
import ac.grim.grimac.utils.math.Vector3dm;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.junit.jupiter.api.Test;

import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class EntityPushTest {
    private static final double EPSILON = 1.0E-9;
    private static final double MINIMUM_MOVEMENT = 0.003;

    @Test
    void containsEveryVanillaPush() {
        Random random = new Random(1);

        for (int i = 0; i < 20_000; i++) {
            double x = random.nextDouble() * 4 - 2;
            double z = random.nextDouble() * 4 - 2;
            double sizeX = random.nextDouble() * random.nextDouble() * 2;
            double sizeZ = random.nextDouble() * random.nextDouble() * 2;
            EntityPush push = EntityPush.from(new SimpleCollisionBox(x, 0, z, x + sizeX, 0, z + sizeZ, false), 0, 0);

            for (int j = 0; j < 50; j++) {
                double[] vanilla = vanillaPush(x + sizeX * random.nextDouble(), z + sizeZ * random.nextDouble());
                assertTrue(vanilla[0] >= push.minX() - EPSILON && vanilla[0] <= push.maxX() + EPSILON);
                assertTrue(vanilla[1] >= push.minZ() - EPSILON && vanilla[1] <= push.maxZ() + EPSILON);
            }
        }
    }

    @Test
    void matchesVanillaForAKnownPosition() {
        EntityPush push = EntityPush.from(new SimpleCollisionBox(0.4, 0, -0.2, 0.4, 0, -0.2, false), 0, 0);
        double[] vanilla = vanillaPush(0.4, -0.2);

        assertEquals(vanilla[0], push.minX(), EPSILON);
        assertEquals(0, push.maxX());
        assertEquals(0, push.minZ());
        assertEquals(vanilla[1], push.maxZ(), EPSILON);
    }

    @Test
    void neverPushesTowardsTheEntity() {
        EntityPush push = EntityPush.from(new SimpleCollisionBox(-0.1, 0, 0.3, 0.1, 0, 0.6, false), 0, 0);

        assertEquals(0, push.maxZ());
        assertTrue(push.minZ() < 0);
    }

    @Test
    void onlyReachesWallsAwayFromTheEntity() {
        EntityPush push = EntityPush.from(new SimpleCollisionBox(-0.4, 0, 0, -0.4, 0, 0, false), 0, 0);

        assertTrue(push.canPushX(1));
        assertFalse(push.canPushX(-1));
        assertFalse(push.canPushX(0));
        assertFalse(push.canPushZ(1));
        assertFalse(push.canPushZ(-1));
    }

    @Test
    void containsEverySpeedVanillaRoundsAfterThePush() {
        Random random = new Random(2);

        for (int i = 0; i < 200_000; i++) {
            boolean together = random.nextBoolean();
            Vector3dm velocity = new Vector3dm(smallSpeed(random), 0, smallSpeed(random));
            Vector3dm rounded = vanillaRound(velocity.getX(), velocity.getZ(), together);
            EntityPush push = new EntityPush(Math.min(0, smallSpeed(random)), Math.max(0, smallSpeed(random)), Math.min(0, smallSpeed(random)), Math.max(0, smallSpeed(random)));
            EntityPush range = push.round(velocity, MINIMUM_MOVEMENT, together);

            for (int j = 0; j < 20; j++) {
                Vector3dm vanilla = vanillaRound(
                        velocity.getX() + push.minX() + (push.maxX() - push.minX()) * random.nextDouble(),
                        velocity.getZ() + push.minZ() + (push.maxZ() - push.minZ()) * random.nextDouble(), together);
                double x = vanilla.getX() - rounded.getX();
                double z = vanilla.getZ() - rounded.getZ();
                assertTrue(x >= range.minX() - EPSILON && x <= range.maxX() + EPSILON);
                assertTrue(z >= range.minZ() - EPSILON && z <= range.maxZ() + EPSILON);
            }

            assertTrue(range.minX() >= push.minX() - MINIMUM_MOVEMENT - EPSILON && range.maxX() <= push.maxX() + MINIMUM_MOVEMENT + EPSILON);
            assertTrue(range.minZ() >= push.minZ() - MINIMUM_MOVEMENT - EPSILON && range.maxZ() <= push.maxZ() + MINIMUM_MOVEMENT + EPSILON);
        }
    }

    @Test
    void stopsAPlayerWhenThePushLeavesAlmostNoSpeed() {
        EntityPush push = new EntityPush(0, 0.0076, 0, 0);

        assertEquals(0.0104, push.round(new Vector3dm(-0.0104, 0, 0), MINIMUM_MOVEMENT, false).maxX(), EPSILON);
        assertEquals(0.0104, push.round(new Vector3dm(-0.0104, 0, 0), MINIMUM_MOVEMENT, true).maxX(), EPSILON);
        assertEquals(0.0076, push.round(new Vector3dm(-0.0104, 0, 0.004), MINIMUM_MOVEMENT, true).maxX(), EPSILON);
    }

    @Test
    void changesNothingWithoutAPush() {
        assertEquals(EntityPush.NONE, EntityPush.NONE.round(new Vector3dm(0.002, 0, 0.1), MINIMUM_MOVEMENT, false));
        assertEquals(EntityPush.NONE, EntityPush.NONE.round(new Vector3dm(0.002, 0, 0.002), MINIMUM_MOVEMENT, true));
    }

    @Test
    void usesTheNextStepWhereEntitiesCanTickBeforeThePlayer() {
        PacketEntity entity = mock(PacketEntity.class);
        when(entity.getPossibleLocationBoxes()).thenAnswer(invocation -> new SimpleCollisionBox(-0.4, 0, 0, -0.4, 0, 0, false));
        when(entity.getNextPossibleLocationBoxes()).thenAnswer(invocation -> new SimpleCollisionBox(0.4, 0, 0, 0.4, 0, 0, false));

        assertEquals(0, EntityPush.from(playerOn(ClientVersion.V_1_13_2), entity).minX());
        assertTrue(EntityPush.from(playerOn(ClientVersion.V_1_14), entity).minX() < 0);
        assertTrue(EntityPush.from(playerOn(ClientVersion.V_1_16_4), entity).minX() < 0);
        assertEquals(0, EntityPush.from(playerOn(ClientVersion.V_1_17), entity).minX());
    }

    private static double smallSpeed(Random random) {
        return (random.nextDouble() * 2 - 1) * (random.nextBoolean() ? 0.006 : 0.05);
    }

    private static Vector3dm vanillaRound(double x, double z, boolean together) {
        if (together) return x * x + z * z < 9.0E-6 ? new Vector3dm() : new Vector3dm(x, 0, z);
        return new Vector3dm(Math.abs(x) < 0.003 ? 0 : x, 0, Math.abs(z) < 0.003 ? 0 : z);
    }

    private static GrimPlayer playerOn(ClientVersion version) {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(version);
        return player;
    }

    private static double[] vanillaPush(double entityX, double entityZ) {
        double x = entityX;
        double z = entityZ;
        double distance = Math.max(Math.abs(x), Math.abs(z));
        if (distance < 0.01F) return new double[]{0, 0};

        distance = Math.sqrt(distance);
        x /= distance;
        z /= distance;
        double strength = Math.min(1.0 / distance, 1.0);
        return new double[]{-x * strength * 0.05F, -z * strength * 0.05F};
    }
}
