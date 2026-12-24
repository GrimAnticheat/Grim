package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class ExactLandingTest {
    private static final double EPSILON = SimpleCollisionBox.COLLISION_EPSILON;
    private static PacketEventsAPI<?> previousApi;

    @BeforeAll
    static void setUp() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class, RETURNS_DEEP_STUBS);
        when(api.getServerManager().getVersion()).thenReturn(ServerVersion.V_26_3);
        PacketEvents.setAPI(api);
    }

    @AfterAll
    static void tearDown() {
        PacketEvents.setAPI(previousApi);
    }

    @Test
    void onlyTheEpsilonReachesTheGround() {
        assertTrue(Collisions.barelyReachesGround(-EPSILON, 0));
        // Sinking in lava from y=33 to y=31, the floor is as far away as the last tick moves
        double y = 33, velocity = -0.02;
        while (y + velocity > 31 + 1.0E-9) {
            y += velocity;
            velocity = velocity * 0.5 - 0.02;
        }
        assertTrue(Collisions.barelyReachesGround(velocity - EPSILON, 31 - y));
    }

    @Test
    void aRealCollisionIsNot() {
        assertFalse(Collisions.barelyReachesGround(-0.0784 - EPSILON, 0));
        assertFalse(Collisions.barelyReachesGround(-0.04 - EPSILON, -0.039));
    }

    @Test
    void noCollisionIsNot() {
        assertFalse(Collisions.barelyReachesGround(-0.04 - EPSILON, -0.04 - EPSILON));
        assertFalse(Collisions.barelyReachesGround(0.42, 0.2));
    }
}
