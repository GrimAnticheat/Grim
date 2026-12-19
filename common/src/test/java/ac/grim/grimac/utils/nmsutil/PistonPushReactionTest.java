package ac.grim.grimac.utils.nmsutil;

import ac.grim.grimac.utils.nmsutil.PistonPushReaction.Reaction;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PistonPushReactionTest {

    private static PacketEventsAPI<?> before;

    // The block types read their mappings through the API's settings, and look a name up for the server's version
    @BeforeAll
    static void packetEvents() {
        before = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        ServerManager server = mock(ServerManager.class);
        when(server.getVersion()).thenReturn(ServerVersion.getLatest());
        when(api.getServerManager()).thenReturn(server);
        PacketEvents.setAPI(api);
    }

    @AfterAll
    static void restore() {
        PacketEvents.setAPI(before);
    }

    // Each of these is the last name on a line of its list, or the first on the next. A name that isn't read is pushed
    // like stone: dust behind a slime block then counts as a block the slime drags along
    @Test
    void namesEitherSideOfALineBreakAreRead() {
        assertEquals(Reaction.DESTROY, PistonPushReaction.of(StateTypes.REDSTONE_WIRE));
        assertEquals(Reaction.DESTROY, PistonPushReaction.of(StateTypes.TRIPWIRE));
        assertEquals(Reaction.DESTROY, PistonPushReaction.of(StateTypes.IRON_DOOR));
        assertEquals(Reaction.BLOCK, PistonPushReaction.of(StateTypes.MOVING_PISTON));
        assertEquals(Reaction.PUSH_ONLY, PistonPushReaction.of(StateTypes.CYAN_GLAZED_TERRACOTTA));
        assertTrue(PistonPushReaction.hasBlockEntity(StateTypes.DISPENSER));
    }

    @Test
    void namesInsideALineAreRead() {
        assertEquals(Reaction.DESTROY, PistonPushReaction.of(StateTypes.REDSTONE_TORCH));
        assertEquals(Reaction.BLOCK, PistonPushReaction.of(StateTypes.PISTON_HEAD));
        assertEquals(Reaction.NORMAL, PistonPushReaction.of(StateTypes.SLIME_BLOCK));
    }

    // lily_pad starts a line too. Read as stone, a sticky piston pulls it in our copy of the world and never on the server
    @Test
    void aLilyPadIsNeverPulled() {
        assertEquals(Reaction.DESTROY, PistonPushReaction.of(StateTypes.LILY_PAD));
    }
}
