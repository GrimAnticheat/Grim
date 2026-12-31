package ac.grim.grimac.predictionengine;

import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.math.VectorUtils;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ShulkerPushHandlerTest {
    private GrimPlayer player;
    private ShulkerPushHandler handler;

    @BeforeEach
    void setUp() {
        player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_21_4);
        player.friction = 0.5F;
        player.clientVelocity = new Vector3dm();
        handler = new ShulkerPushHandler(player);
    }

    private static VectorData walk(double speed) {
        return new VectorData(new Vector3dm(speed, 0, 0), VectorData.VectorType.Normal);
    }

    private SimpleCollisionBox getPossible(VectorData vector) {
        SimpleCollisionBox box = new SimpleCollisionBox(vector.vector, vector.vector.clone());
        handler.expand(vector, box);
        return box;
    }

    private double move(double target, double... speeds) {
        VectorData best = null;
        Vector3dm movement = null;
        for (double speed : speeds) {
            VectorData vector = walk(speed);
            Vector3dm possible = VectorUtils.cutBoxToVector(new Vector3dm(target, 0, 0), getPossible(vector));
            if (Math.abs(possible.getX() - target) > 1e-5) continue;
            handler.addPossibleSpeed(vector, possible);
            if (best != null) continue;
            best = vector;
            movement = possible;
        }

        return handler.getCarriedVelocity(best, movement).getX();
    }

    @Test
    void pushIsNotCarriedOver() {
        for (int i = 0; i < 5; i++) {
            handler.tick();
            handler.addPush(BlockFace.EAST, 0.11);
            assertEquals(0, move(0.11, 0), 1e-9);
        }

        handler.tick();
        assertEquals(0, getPossible(walk(0)).maxX, 1e-9);
    }

    @Test
    void ownSpeedIsKept() {
        handler.tick();
        handler.addPush(BlockFace.EAST, 0.11);
        assertEquals(0.2, move(0.31, 0.2), 1e-9);
    }

    @Test
    void everySpeedThatFitsIsKept() {
        handler.tick();
        handler.addPush(BlockFace.EAST, 0.11);
        player.clientVelocity = new Vector3dm(move(0.2, 0.2, 0.1) * player.friction, 0, 0);

        handler.tick();
        SimpleCollisionBox possible = getPossible(new VectorData(player.clientVelocity, VectorData.VectorType.Normal));
        assertEquals(0.05, possible.minX, 1e-9);
        assertEquals(0.1, possible.maxX, 1e-9);
    }

    @Test
    void onlyThisAndTheNextTickCanChangeOnGround() {
        handler.tick();
        assertFalse(handler.couldFlipOnGround());
        handler.addPush(BlockFace.UP, 0.11);
        assertTrue(handler.couldFlipOnGround());
        handler.tick();
        assertTrue(handler.couldFlipOnGround());
        handler.tick();
        assertFalse(handler.couldFlipOnGround());
    }
}
