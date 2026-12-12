package ac.grim.grimac.utils.collisions;

import ac.grim.grimac.events.packets.PacketWorldBorder;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.EntityFluidInteractionV26_4;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.chunks.Column;
import ac.grim.grimac.utils.collisions.datatypes.CollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.ComplexCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.DynamicCollisionBox;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.HitData;
import ac.grim.grimac.utils.data.packetentity.PacketEntitySelf;
import ac.grim.grimac.utils.enums.FluidTag;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.latency.CompensatedWorld;
import ac.grim.grimac.utils.math.TrigHandler;
import ac.grim.grimac.utils.nmsutil.BlockProperties;
import ac.grim.grimac.utils.nmsutil.Collisions;
import ac.grim.grimac.utils.nmsutil.WorldRayTrace;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateType;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3i;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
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
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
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
        VanillaShape shape = BlockGeometry.forClient(CLIENT).collision(cauldron);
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
    void movementQueriesMatchMaterializedBoxesAtWorldCoordinates() {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        int x = 29999980, y = -24, z = -29999980;
        SimpleCollisionBox query = new SimpleCollisionBox(x + .4, y + .6, z + .4, x + .6, y + .8, z + .6);
        for (StateType type : List.of(StateTypes.STONE, StateTypes.TORCH, StateTypes.CAULDRON,
                StateTypes.STONE_SLAB, StateTypes.OAK_FENCE)) {
            WrappedBlockState state = WrappedBlockState.getDefaultState(CLIENT, type);
            CollisionBox box = CollisionData.getData(type).getMovementCollisionBox(player, CLIENT, state, x, y, z);
            assertEquals(box.isFullBlock(), CollisionData.isFullBlock(player, state, x, y, z));
            assertEquals(box.isNull(), CollisionData.isEmpty(player, state, x, y, z));
            assertEquals(box.isIntersected(query), CollisionData.intersects(player, state, x, y, z, query));
            List<SimpleCollisionBox> parts = new ArrayList<>();
            box.downCast(parts);
            assertEquals(parts.stream().mapToDouble(part -> part.maxY - y).max().orElse(0),
                    BlockProperties.getBlockCollisionHeight(player, state));
        }
    }

    @Test
    void cameraFluidHeightUsesBottomFaceAndKeepsBlockOverrides() throws ReflectiveOperationException {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField(player, "compensatedWorld", world);
        WrappedBlockState lava = WrappedBlockState.getDefaultState(CLIENT, StateTypes.LAVA);
        var interaction = new EntityFluidInteractionV26_4(player) {
            double top() {
                return getFluidTopForCamera(lava, FluidTag.LAVA, 3, 5, 7, 5.875);
            }
        };
        when(world.getBlock(3, 6, 7)).thenReturn(
                WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE_SLAB),
                WrappedBlockState.getDefaultState(CLIENT, StateTypes.CAULDRON),
                WrappedBlockState.getDefaultState(CLIENT, StateTypes.HONEY_BLOCK),
                WrappedBlockState.getDefaultState(CLIENT, StateTypes.OAK_LEAVES));
        assertEquals(6, interaction.top());
        assertEquals(5.875, interaction.top());
        assertEquals(6, interaction.top());
        assertEquals(5.875, interaction.top());
    }

    @Test
    void placementChecksReuseScratchBoxesWithoutChangingTheSharedSlab() throws ReflectiveOperationException {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        CompensatedWorld world = mock(CompensatedWorld.class);
        setPlayerField(player, "compensatedWorld", world);
        WrappedBlockState slab = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE_SLAB);
        when(world.getBlock(any(Vector3i.class))).thenReturn(slab);
        ItemStack stack = ItemStack.builder().type(ItemTypes.STONE).amount(1).build();
        BlockPlace place = new BlockPlace(player, InteractionHand.MAIN_HAND, new Vector3i(0, 2, 0),
                1, BlockFace.UP, stack, null, 0);
        assertTrue(place.isFaceFullCenter(BlockFace.UP));
        assertTrue(place.isFaceRigid(BlockFace.UP));
        assertFalse(place.isFullFace(BlockFace.DOWN));
        SimpleCollisionBox[] copy = new SimpleCollisionBox[1];
        assertEquals(1, CollisionData.getData(slab.getType()).writeMovementBoxes(player, CLIENT, slab, copy));
        assertEquals(.5, copy[0].maxY);
    }

    @Test
    void combinedHitboxKeepsInvertedBoundsAndHeldItemFallback() {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        Vector3i pos = new Vector3i(-12, 4, 8);
        WrappedBlockState cauldron = WrappedBlockState.getDefaultState(CLIENT, StateTypes.CAULDRON);
        SimpleCollisionBox bounds = HitboxData.getCombinedBox(player, null, cauldron, pos);
        assertTrue(bounds.minX > bounds.maxX);
        assertTrue(bounds.minZ > bounds.maxZ);
        bounds.offset(100, 100, 100);
        assertEquals(bounds.minX - 100, HitboxData.getCombinedBox(player, null, cauldron, pos).minX);

        WrappedBlockState scaffolding = WrappedBlockState.getDefaultState(CLIENT, StateTypes.SCAFFOLDING);
        SimpleCollisionBox held = HitboxData.getCombinedBox(player, StateTypes.SCAFFOLDING, scaffolding, pos);
        assertEquals(pos.x, held.minX);
        assertEquals(pos.x + 1, held.maxX);
        assertTrue(HitboxData.getCombinedBox(player, null, scaffolding, pos).minX > held.minX);

        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_8);
        WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
        assertTrue(CollisionData.isFullBlock(player, stone));
        assertTrue(CollisionData.intersects(player, stone, pos.x, pos.y, pos.z, held));
        assertFalse(CollisionData.isEmpty(player, stone, pos.x, pos.y, pos.z));
    }

    @Test
    void cauldronRayKeepsOutlinePositionAndUsesCloserInteractionFace() throws ReflectiveOperationException {
        HitData hit = castRay(StateTypes.CAULDRON, .125, 2, .5, -90, (float) Math.toDegrees(Math.atan(2)), 5);
        assertNotNull(hit);
        assertEquals(BlockFace.UP, hit.closestDirection());
        assertEquals(.875, hit.blockHitLocation().getX(), 1e-6);
        assertEquals(.5, hit.blockHitLocation().getY(), .001);
        assertEquals(.5, hit.blockHitLocation().getZ(), .001);
    }

    @Test
    void cauldronRayStartingInsideInteractionShape() throws ReflectiveOperationException {
        HitData hit = castRay(StateTypes.CAULDRON, .84, .75, .5, -90, (float) Math.toDegrees(Math.atan(2)), 5);
        assertNotNull(hit);
        assertEquals(BlockFace.UP, hit.closestDirection());
        assertEquals(.875, hit.blockHitLocation().getX(), 1e-6);
        assertEquals(.68, hit.blockHitLocation().getY(), .001);
    }

    @Test
    void stoneRayStartingInsideOrOnItsBoundary() throws ReflectiveOperationException {
        HitData inside = castRay(StateTypes.STONE, .5, .5, .5, 0, 0, 4);
        assertEquals(BlockFace.NORTH, inside.closestDirection());
        assertEquals(.504, inside.blockHitLocation().getZ(), 1e-7);
        HitData entering = castRay(StateTypes.STONE, .5, .5, 0, 0, 0, 4);
        assertEquals(BlockFace.NORTH, entering.closestDirection());
        assertEquals(.004, entering.blockHitLocation().getZ(), 1e-7);
        assertNull(castRay(StateTypes.STONE, .5, .5, 1, 0, 0, 4));
        assertNull(castRay(StateTypes.STONE, .5, .5, .5, 0, 0, .0001));
        assertNull(castRay(StateTypes.STONE, .5, .5, .5, 0, 0, 0));
    }

    @Test
    void rayEntryAndInsideTiesUseDifferentAxisOrders() {
        VanillaShape stone = BlockGeometry.movement(CLIENT, WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE));
        Vector3d start = new Vector3d(.5, .5, .5);
        // Unequal double components become equal in the client's float direction comparison.
        Vector3d end = new Vector3d(1.50000001, 1.5, 1.5);
        assertEquals(BlockFace.DOWN, stone.clip(CLIENT, start, end, 0, 0, 0).second());
        assertEquals(BlockFace.UP, stone.clip(ClientVersion.V_1_13_2, start, end, 0, 0, 0).second());
        assertEquals(BlockFace.WEST, stone.clip(CLIENT, new Vector3d(-1, -1, -1), start, 0, 0, 0).second());
        assertNull(stone.clip(CLIENT, new Vector3d(-1, .5, .5), new Vector3d(0, .5, .5), 0, 0, 0));
    }

    private static HitData castRay(StateType type, double x, double y, double z, float yaw, float pitch, double distance)
            throws ReflectiveOperationException {
        WrappedBlockState state = WrappedBlockState.getDefaultState(CLIENT, type);
        WrappedBlockState air = WrappedBlockState.getDefaultState(CLIENT, StateTypes.AIR);
        CompensatedWorld world = mock(CompensatedWorld.class);
        when(world.getBlock(anyInt(), anyInt(), anyInt())).thenReturn(air);
        when(world.getBlock(0, 0, 0)).thenReturn(state);
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.getClientVersion()).thenReturn(CLIENT);
        CompensatedEntities entities = mock(CompensatedEntities.class);
        entities.self = mock(PacketEntitySelf.class);
        when(entities.self.getAttributeValue(Attributes.BLOCK_INTERACTION_RANGE)).thenReturn(distance);
        setPlayerField(player, "compensatedWorld", world);
        setPlayerField(player, "compensatedEntities", entities);
        setPlayerField(player, "trigHandler", new TrigHandler(player));
        player.x = x;
        player.y = y;
        player.z = z;
        player.yaw = yaw;
        player.pitch = pitch;

        return WorldRayTrace.getNearestBlockHitResult(player, null, false, false, false);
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
            assertTrue(geometry.collision(stone).at(0, 0, 0).isFullBlock());
            // These states carry contextual sentinels in the archive and must reach Grim's player-dependent builders.
            assertNull(geometry.collision(WrappedBlockState.getDefaultState(version, StateTypes.LILY_PAD)));
            assertNull(geometry.outline(WrappedBlockState.getDefaultState(version, StateTypes.BREWING_STAND)));
            WrappedBlockState unknown = mock(WrappedBlockState.class);
            when(unknown.getGlobalId()).thenReturn(Integer.MAX_VALUE);
            assertNull(geometry.collision(unknown));
        }
    }

    @Test
    void legacyFarmlandKeepsItsPlayerHeightFallback() throws Exception {
        ClientVersion version = ClientVersion.V_1_10;
        try (DataInputStream in = new DataInputStream(getClass().getResourceAsStream("/block-geometry/vanilla-shapes-java.bgeo"))) {
            assertNull(BlockGeometry.read(in, version.getProtocolVersion())
                    .collision(WrappedBlockState.getDefaultState(version, StateTypes.FARMLAND)));
        }
    }

    @Test
    void futureProtocolDoesNotReuseLastPalette() throws Exception {
        try (DataInputStream in = new DataInputStream(getClass().getResourceAsStream("/block-geometry/vanilla-shapes-java.bgeo"))) {
            assertNull(BlockGeometry.read(in, CLIENT.getProtocolVersion() + 1));
        }
    }
}
