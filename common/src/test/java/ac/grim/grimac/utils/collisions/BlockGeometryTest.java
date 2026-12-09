package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.events.packets.PacketWorldBorder;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.chunks.Column;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.WorldRayTrace;
import ac.grim.grimac.utils.data.HitData;
import ac.grim.grimac.utils.data.packetentity.PacketEntitySelf;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.math.TrigHandler;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.DynamicCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.DataInputStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlockGeometryTest {
    private static final ClientVersion CLIENT = ClientVersion.V_26_4;
    private static PacketEventsAPI<?> previous;

    @BeforeAll
    static void loadMappings() {
        previous = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(server.getVersion()).thenReturn(ServerVersion.V_26_4);
        when(api.getServerManager()).thenReturn(server);
        PacketEvents.setAPI(api);
    }

    @AfterAll
    static void restoreApi() {
        PacketEvents.setAPI(previous);
    }

    @Test
    void movementAndOutlineUseSeparateShapes() {
        WrappedBlockState torch = WrappedBlockState.getDefaultState(CLIENT, StateTypes.TORCH);
        CollisionBox movement = CollisionData.getData(torch.getType()).getMovementCollisionBox(null, CLIENT, torch);
        assertTrue(movement.isNull());
        SimpleCollisionBox outline = assertInstanceOf(SimpleCollisionBox.class,
                HitboxData.getBlockHitbox(null, null, CLIENT, torch, true, -12, 4, 8));
        assertEquals(-12 + 6 / 16.0, outline.minX);
        assertEquals(4 + 10 / 16.0, outline.maxY);
        assertEquals(8 + 10 / 16.0, outline.maxZ);
    }

    @Test
    void compoundBoxesAreIndependentAndPreserveWorldSpaceContactRules() {
        WrappedBlockState cauldron = WrappedBlockState.getDefaultState(CLIENT, StateTypes.CAULDRON);
        CollisionData data = CollisionData.getData(cauldron.getType());
        SimpleCollisionBox[] parts = new SimpleCollisionBox[ComplexCollisionBox.DEFAULT_MAX_COLLISION_BOX_SIZE];
        int count = data.writeMovementBoxes(null, CLIENT, cauldron, parts);
        assertTrue(count > 1);
        VanillaShape shape = BlockGeometry.forClient(CLIENT).collision(CLIENT, cauldron);
        int x = 29999980, y = -24, z = -29999980;
        List<SimpleCollisionBox> translated = new ArrayList<>();
        shape.appendBoxes(translated, x, y, z);
        assertEquals(count, translated.size());
        for (int i = 0; i < count; i++) {
            assertEquals(x + parts[i].minX, translated.get(i).minX);
            assertEquals(z + parts[i].maxZ, translated.get(i).maxZ);
        }
        SimpleCollisionBox center = new SimpleCollisionBox(x + .4, y + .6, z + .4, x + .6, y + .8, z + .6);
        assertFalse(shape.isIntersected(center, x, y, z));
        SimpleCollisionBox rim = new SimpleCollisionBox(x, y + 1, z, x + 1, y + 2, z + 1);
        assertTrue(shape.isCollided(rim, x, y, z));
        assertFalse(shape.isIntersected(rim, x, y, z));
        parts[0].offset(100, 100, 100);
        assertEquals(count, data.writeMovementBoxes(null, CLIENT, cauldron, parts));
        assertEquals(x + parts[0].minX, translated.get(0).minX);
    }

    @Test
    void chunkScanCollectsBoxesAndDistinguishesContactFromIntersection() throws ReflectiveOperationException {
        WrappedBlockState slab = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE_SLAB);
        WrappedBlockState air = WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR);
        BaseChunk section = mock(BaseChunk.class);
        when(section.get(eq(CLIENT), anyInt(), anyInt(), anyInt(), eq(false))).thenReturn(air);
        when(section.get(CLIENT, 3, 5, 7, false)).thenReturn(slab);
        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getMaxHeight()).thenReturn(16);
        when(world.getChunk(0, 0)).thenReturn(new Column(0, 0, new BaseChunk[]{section}, new long[1], 0));
        CheckManager checks = mock(CheckManager.class);
        PacketWorldBorder border = mock(PacketWorldBorder.class);
        when(checks.get(PacketWorldBorder.class)).thenReturn(border);
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        setPlayerField(player, "compensatedWorld", world);
        setPlayerField(player, "checkManager", checks);

        SimpleCollisionBox query = new SimpleCollisionBox(3.2, 5.5, 7.2, 3.8, 6, 7.8);
        List<SimpleCollisionBox> boxes = new ArrayList<>();
        Collisions.getCollisionBoxes(player, query, boxes, false);
        assertEquals(1, boxes.size());
        assertEquals(5.5, boxes.get(0).maxY);
        assertTrue(Collisions.getCollisionBoxes(player, query, null, true));
        List<WrappedBlockState> hits = new ArrayList<>();
        Collisions.forEachCollisionBox(player, query, (state, x, y, z) -> hits.add(state));
        assertTrue(hits.isEmpty());
        query.offset(0, -0.01, 0);
        Collisions.forEachCollisionBox(player, query, (state, x, y, z) -> hits.add(state));
        assertEquals(List.of(slab), hits);
    }

    @Test
    void cauldronRayKeepsOutlinePositionAndUsesCloserInteractionFace() throws ReflectiveOperationException {
        WrappedBlockState cauldron = WrappedBlockState.getDefaultState(CLIENT, StateTypes.CAULDRON);
        WrappedBlockState air = WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR);
        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlock(0, 0, 0)).thenReturn(cauldron);
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        CompensatedEntities entities = mock(CompensatedEntities.class);
        entities.self = mock(PacketEntitySelf.class);
        when(entities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE)).thenReturn(5.0);
        setPlayerField(player, "compensatedWorld", world);
        setPlayerField(player, "compensatedEntities", entities);
        setPlayerField(player, "trigHandler", new TrigHandler(player));
        player.x = .125;
        player.y = 2;
        player.z = .5;
        player.yaw = -90;
        player.pitch = (float) Math.toDegrees(Math.atan(2));

        HitData hit = WorldRayTrace.getNearestBlockHitResult(player, null, false, false, false);
        assertNotNull(hit);
        assertEquals(BlockFace.UP, hit.closestDirection());
        assertEquals(.875, hit.blockHitLocation().getX(), 1e-6);
        assertEquals(.5, hit.blockHitLocation().getY(), .001);
        assertEquals(.5, hit.blockHitLocation().getZ(), .001);
    }

    private static void setPlayerField(GrimPlayer player, String name, Object value) throws ReflectiveOperationException {
        // These paths read final fields directly, without invoking the platform player constructor.
        var field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    @Test
    void contextualBlocksAndTranslatedClientsKeepTheirBuilders() {
        WrappedBlockState snow = WrappedBlockState.getDefaultState(CLIENT, StateTypes.POWDER_SNOW);
        assertInstanceOf(DynamicCollisionBox.class, CollisionData.getData(snow.getType())
                .getMovementCollisionBox(null, CLIENT, snow, 2, 4, 6));
        assertNull(BlockGeometry.forClient(ClientVersion.V_1_8));
        assertInstanceOf(DynamicCollisionBox.class, CollisionData.getData(StateTypes.FARMLAND)
                .getMovementCollisionBox(null, ClientVersion.V_1_10, WrappedBlockState.getDefaultState(CLIENT, StateTypes.FARMLAND)));
    }

    @Test
    void scaffoldingOutlineFollowsHeldItem() {
        WrappedBlockState state = WrappedBlockState.getDefaultState(CLIENT, StateTypes.SCAFFOLDING);
        assertTrue(HitboxData.getBlockHitbox(null, StateTypes.SCAFFOLDING, CLIENT, state, true, 0, 0, 0).isFullBlock());
        SimpleCollisionBox middle = new SimpleCollisionBox(.4, .4, .4, .6, .6, .6);
        assertFalse(HitboxData.getBlockHitbox(null, null, CLIENT, state, true, 0, 0, 0).isIntersected(middle));
    }

    @Test
    void legacyStateIdsAndUnknownStates() throws Exception {
        ClientVersion version = ClientVersion.V_1_8;
        try (DataInputStream in = new DataInputStream(getClass().getResourceAsStream("/block-geometry/vanilla-shapes-java.bgeo"))) {
            BlockGeometry geometry = BlockGeometry.read(in, version.getProtocolVersion());
            WrappedBlockState stone = WrappedBlockState.getDefaultState(version, StateTypes.STONE);
            assertTrue(geometry.collision(version, stone).at(0, 0, 0).isFullBlock());
            WrappedBlockState unknown = mock(WrappedBlockState.class);
            when(unknown.getGlobalId()).thenReturn(Integer.MAX_VALUE);
            assertNull(geometry.collision(version, unknown));
        }
    }

    @Test
    void futureProtocolDoesNotReuseLastPalette() throws Exception {
        try (DataInputStream in = new DataInputStream(getClass().getResourceAsStream("/block-geometry/vanilla-shapes-java.bgeo"))) {
            assertNull(BlockGeometry.read(in, CLIENT.getProtocolVersion() + 1));
        }
    }
}
