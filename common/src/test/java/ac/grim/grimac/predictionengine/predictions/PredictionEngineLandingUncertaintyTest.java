package ac.grim.grimac.predictionengine.predictions;

import ac.grim.grimac.checks.impl.velocity.ExplosionHandler;
import ac.grim.grimac.checks.impl.velocity.KnockbackHandler;
import ac.grim.grimac.manager.CheckManager;
import ac.grim.grimac.manager.LastInstanceManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.predictionengine.PointThreeEstimator;
import ac.grim.grimac.predictionengine.SneakingEstimator;
import ac.grim.grimac.predictionengine.UncertaintyHandler;
import ac.grim.grimac.utils.collisions.datatypes.SimpleCollisionBox;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.packetentity.PacketEntitySelf;
import ac.grim.grimac.utils.latency.CompensatedEntities;
import ac.grim.grimac.utils.math.Vector3dm;
import ac.grim.grimac.utils.nmsutil.StuckSpeed;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.attribute.Attributes;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class PredictionEngineLandingUncertaintyTest {
    private static final double STANDARD_GRAVITY_Y = -0.08 * 0.98F;
    private static final double SLOW_FALLING_Y = -0.01 * 0.98F;
    private static final double THRESHOLD = 0.0002;

    private static PacketEventsAPI<?> previousApi;

    private GrimPlayer player;
    private PacketEntitySelf self;
    private CompensatedEntities compensatedEntities;
    private PredictionEngine engine;

    @BeforeAll
    static void enablePacketEvents() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getNettyManager()).thenReturn(new NettyManagerImpl());
        when(api.getServerManager()).thenReturn(server);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        when(server.getVersion()).thenReturn(ServerVersion.V_1_21_4);
        PacketEvents.setAPI(api);
    }

    @AfterAll
    static void restorePacketEvents() {
        PacketEvents.setAPI(previousApi);
    }

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        player = mock(GrimPlayer.class);
        self = mock(PacketEntitySelf.class);
        compensatedEntities = mock(CompensatedEntities.class);
        CheckManager checkManager = mock(CheckManager.class);
        SneakingEstimator sneaking = mock(SneakingEstimator.class);
        when(sneaking.getSneakingPotentialHiddenVelocity()).thenReturn(new SimpleCollisionBox());
        doReturn(sneaking).when(checkManager).get(SneakingEstimator.class);
        when(checkManager.getKnockbackHandler()).thenReturn(mock(KnockbackHandler.class));
        when(checkManager.getExplosionHandler()).thenReturn(mock(ExplosionHandler.class));

        when(player.getClientVersion()).thenReturn(ClientVersion.V_1_21_4);
        when(player.getMovementThreshold()).thenReturn(THRESHOLD);
        when(player.inVehicle()).thenReturn(false);

        when(self.getAttributeValue(Attributes.GRAVITY)).thenReturn(0.08);
        when(compensatedEntities.getSlowFallingAmplifier()).thenReturn(OptionalInt.empty());
        when(compensatedEntities.getPotionLevelForPlayer(PotionTypes.LEVITATION)).thenReturn(OptionalInt.empty());
        set(CompensatedEntities.class, compensatedEntities, "self", self);

        set(GrimPlayer.class, player, "checkManager", checkManager);
        set(GrimPlayer.class, player, "lastInstanceManager", mock(LastInstanceManager.class));
        set(GrimPlayer.class, player, "uncertaintyHandler", new UncertaintyHandler(player));
        set(GrimPlayer.class, player, "pointThreeEstimator", new PointThreeEstimator(player));
        set(GrimPlayer.class, player, "compensatedEntities", compensatedEntities);

        player.hasGravity = true;
        player.uncertaintyHandler.onGroundUncertain = true;
        engine = new PredictionEngine();
    }

    private static void set(Class<?> type, Object owner, String name, Object value) throws ReflectiveOperationException {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        field.set(owner, value);
    }

    @Test
    void leavingGroundWithoutPositionDoesNotResetVerticalVelocity() {
        player.clientClaimsLastOnGround = false;
        VectorData start = new VectorData(new Vector3dm(0, STANDARD_GRAVITY_Y, 0), VectorData.VectorType.Normal);

        Vector3dm result = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, -8.0e-5, 0));

        assertEquals(STANDARD_GRAVITY_Y + THRESHOLD, result.getY(), 1e-9);
    }

    @Test
    void hiddenLandingStillAppliesEndOfTickGravityUnderNormalPhysics() {
        player.clientClaimsLastOnGround = true;
        VectorData start = new VectorData(new Vector3dm(0, STANDARD_GRAVITY_Y, 0), VectorData.VectorType.Normal);

        Vector3dm result = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, -8.0e-5, 0));

        assertEquals(STANDARD_GRAVITY_Y + THRESHOLD, result.getY(), 1e-9);
    }

    @Test
    void hiddenLandingAfterFastFallAllowsPostLandingGravity() {
        player.clientClaimsLastOnGround = true;
        VectorData start = new VectorData(new Vector3dm(0, -0.5, 0), VectorData.VectorType.Normal);

        Vector3dm result = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, STANDARD_GRAVITY_Y, 0));

        assertEquals(STANDARD_GRAVITY_Y, result.getY(), 1e-9);
    }

    @Test
    void hiddenLandingAfterSlowApexFallAllowsPostLandingGravityWithoutAllowingHover() {
        player.clientClaimsLastOnGround = true;
        VectorData start = new VectorData(new Vector3dm(0, -0.05, 0), VectorData.VectorType.Normal);

        Vector3dm postLand = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, STANDARD_GRAVITY_Y, 0));
        assertEquals(STANDARD_GRAVITY_Y, postLand.getY(), 1e-9);

        Vector3dm microDrop = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, -8.0e-5, 0));
        assertEquals(-0.05 + THRESHOLD, microDrop.getY(), 1e-9);
    }

    @Test
    void hiddenLandingWithSlowFallingUsesEffectiveGravity() {
        player.clientClaimsLastOnGround = true;
        when(compensatedEntities.getSlowFallingAmplifier()).thenReturn(OptionalInt.of(0));
        VectorData start = new VectorData(new Vector3dm(0, -0.3, 0), VectorData.VectorType.Normal);

        Vector3dm valid = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, SLOW_FALLING_Y, 0));
        assertEquals(SLOW_FALLING_Y, valid.getY(), 1e-9);

        Vector3dm microDrop = engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, -8.0e-5, 0));
        assertEquals(SLOW_FALLING_Y + THRESHOLD, microDrop.getY(), 1e-9);
    }

    @Test
    void hiddenLandingWithoutGravityOrInSpecialPhysicsKeepsZeroVelocity() {
        player.clientClaimsLastOnGround = true;
        VectorData start = new VectorData(new Vector3dm(0, -0.3, 0), VectorData.VectorType.Normal);

        player.hasGravity = false;
        assertEquals(0.0, engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, 0, 0)).getY(), 1e-9);

        player.hasGravity = true;
        player.wasTouchingWater = true;
        assertEquals(0.0, engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, 0, 0)).getY(), 1e-9);

        player.wasTouchingWater = false;
        when(compensatedEntities.getPotionLevelForPlayer(PotionTypes.LEVITATION)).thenReturn(OptionalInt.of(0));
        assertEquals(0.0, engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, 0, 0)).getY(), 1e-9);

        when(compensatedEntities.getPotionLevelForPlayer(PotionTypes.LEVITATION)).thenReturn(OptionalInt.empty());
        start.stuckSpeedMultiplier = StuckSpeed.COBWEB;
        assertEquals(0.0, engine.handleStartingVelocityUncertainty(player, start, new Vector3dm(0, 0, 0)).getY(), 1e-9);
    }
}
