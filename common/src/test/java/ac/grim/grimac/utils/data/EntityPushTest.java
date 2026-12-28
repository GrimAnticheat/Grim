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
    void keepsSpeedThatIsOnlyRoundedAfterThePush() {
        EntityPush push = EntityPush.beforeRounding(new Vector3dm(-0.002, 0, 0.004));

        assertEquals(new EntityPush(-0.002, 0, 0, 0), push);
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
