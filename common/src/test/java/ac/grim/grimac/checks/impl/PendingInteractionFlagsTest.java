package ac.grim.grimac.checks.impl;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.api.storage.verbose.VerboseBuf;
import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.impl.breaking.MultiBreak;
import ac.grim.grimac.checks.impl.scaffolding.MultiPlace;
import ac.grim.grimac.checks.impl.verbose.VerboseCodecs;
import ac.grim.grimac.checks.type.PostPredictionListener;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.BlockBreak;
import ac.grim.grimac.utils.anticheat.update.BlockPlace;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.DiggingAction;
import com.github.retrooper.packetevents.protocol.world.BlockFace;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import com.github.retrooper.packetevents.util.LogManager;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PendingInteractionFlagsTest {
    private enum Kind { BREAK, PLACE }

    private static final ClientVersion CLIENT = ClientVersion.V_26_3;
    private static PacketEventsAPI<?> previousApi;

    @BeforeAll
    static void enableBlockMappings() {
        previousApi = PacketEvents.getAPI();
        PacketEventsAPI<?> api = mock(PacketEventsAPI.class);
        ServerManager server = mock(ServerManager.class);
        when(api.getServerManager()).thenReturn(server);
        when(server.getVersion()).thenReturn(ServerVersion.V_26_3);
        when(api.getSettings()).thenReturn(new PacketEventsSettings());
        when(api.getLogManager()).thenReturn(mock(LogManager.class));
        PacketEvents.setAPI(api);
        VerboseCodecs.ensureRegistered();
    }

    @AfterAll
    static void restoreApi() {
        PacketEvents.setAPI(previousApi);
    }

    private record Subject(GrimPlayer player, Check check, Consumer<BlockFace> action, PostPredictionListener prediction) {
        void complete() {
            prediction.onPredictionComplete(new PredictionComplete(0.0, null, true));
        }

        void onFlag(Consumer<BlockFace> callback) {
            doAnswer(call -> {
                Verbose.Writer writer = call.getArgument(0);
                int encoded = VerboseBuf.wrap(writer.end().toByteArray()).rvi();
                callback.accept(BlockFace.values()[encoded - 1]);
                return false;
            }).when(check).flag(any(Verbose.Writer.class));
        }
    }

    private static Subject subject(Kind kind) throws ReflectiveOperationException {
        GrimPlayer player = mock(GrimPlayer.class);
        when(player.canSkipTicks()).thenReturn(true);
        when(player.isTickingReliablyFor(3)).thenReturn(true);
        when(player.getClientVersion()).thenReturn(CLIENT);
        Field configField = BaseConfigManager.class.getDeclaredField("config");
        configField.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        try {
            configField.set(manager, mock(ConfigManager.class));
            if (kind == Kind.BREAK) {
                MultiBreak check = mock(MultiBreak.class, withSettings().useConstructor(player).defaultAnswer(CALLS_REAL_METHODS));
                WrappedBlockState stone = WrappedBlockState.getDefaultState(CLIENT, StateTypes.STONE);
                return new Subject(player, check, face -> check.onBlockBreak(new BlockBreak(player,
                        new Vector3i(0, 64, 0), face, face.ordinal(), DiggingAction.START_DIGGING, 0, stone)), check);
            }
            MultiPlace check = mock(MultiPlace.class, withSettings().useConstructor(player).defaultAnswer(CALLS_REAL_METHODS));
            return new Subject(player, check, face -> {
                BlockPlace place = mock(BlockPlace.class);
                place.position = new Vector3i(0, 64, 0);
                place.cursor = new Vector3f(.5f, .5f, .5f);
                when(place.getFace()).thenReturn(face);
                check.onBlockPlace(place);
            }, check);
        } finally {
            configField.set(manager, previous);
        }
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void callbackFailureDoesNotReplayTheInterruptedBatch(Kind kind) throws ReflectiveOperationException {
        Subject subject = subject(kind);
        List<BlockFace> attempted = new ArrayList<>();
        subject.onFlag(face -> {
            attempted.add(face);
            if (face == BlockFace.EAST) {
                subject.action.accept(BlockFace.DOWN);
                throw new IllegalStateException("test listener failed");
            }
        });
        subject.action.accept(BlockFace.NORTH);
        subject.action.accept(BlockFace.UP);
        subject.action.accept(BlockFace.EAST);
        subject.action.accept(BlockFace.SOUTH);

        assertThrows(IllegalStateException.class, subject::complete);
        assertEquals(List.of(BlockFace.UP, BlockFace.EAST), attempted);
        subject.complete();
        subject.complete();
        assertEquals(List.of(BlockFace.UP, BlockFace.EAST, BlockFace.DOWN), attempted);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void reentrantInputWaitsForTheNextPrediction(Kind kind) throws ReflectiveOperationException {
        Subject subject = subject(kind);
        List<BlockFace> attempted = new ArrayList<>();
        subject.onFlag(face -> {
            attempted.add(face);
            if (attempted.size() == 1) {
                subject.action.accept(BlockFace.WEST);
                subject.complete();
            }
        });
        subject.action.accept(BlockFace.NORTH);
        subject.action.accept(BlockFace.UP);
        subject.action.accept(BlockFace.EAST);

        subject.complete();
        assertEquals(List.of(BlockFace.UP, BlockFace.EAST), attempted);
        subject.complete();
        subject.complete();
        assertEquals(List.of(BlockFace.UP, BlockFace.EAST, BlockFace.WEST), attempted);
    }

    @ParameterizedTest
    @EnumSource(Kind.class)
    void predictionEligibilityAndUnreliableTicks(Kind kind) throws ReflectiveOperationException {
        Subject subject = subject(kind);
        List<BlockFace> attempted = new ArrayList<>();
        subject.onFlag(attempted::add);
        subject.action.accept(BlockFace.NORTH);
        subject.action.accept(BlockFace.UP);
        when(subject.player.canSkipTicks()).thenReturn(false);
        subject.complete();
        assertTrue(attempted.isEmpty());
        when(subject.player.canSkipTicks()).thenReturn(true);
        subject.complete();
        assertEquals(List.of(BlockFace.UP), attempted);

        subject.action.accept(BlockFace.SOUTH);
        when(subject.player.isTickingReliablyFor(3)).thenReturn(false);
        subject.complete();
        when(subject.player.isTickingReliablyFor(3)).thenReturn(true);
        subject.action.accept(BlockFace.EAST);
        subject.complete();
        assertEquals(List.of(BlockFace.UP, BlockFace.EAST), attempted);
    }
}
