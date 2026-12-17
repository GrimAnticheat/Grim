package ac.grim.grimac.checks.impl.inventory;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.manager.SetbackTeleportUtil;
import ac.grim.grimac.manager.config.BaseConfigManager;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.update.PositionUpdate;
import ac.grim.grimac.utils.anticheat.update.PredictionComplete;
import ac.grim.grimac.utils.data.PacketStateData;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.data.VehicleData;
import ac.grim.grimac.utils.math.Vector3dm;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.function.Function;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class InventoryDTest {
    private GrimPlayer player;
    private InventoryD check;
    private VehicleData vehicleData;

    @BeforeEach
    void setUp() throws ReflectiveOperationException {
        player = mock(GrimPlayer.class);
        SetbackTeleportUtil setback = mock(SetbackTeleportUtil.class);
        setback.blockOffsets = false;
        when(player.getSetbackTeleportUtil()).thenReturn(setback);

        vehicleData = new VehicleData();
        setField("vehicleData", vehicleData);
        setField("packetStateData", new PacketStateData());
        setField("lastBlockPlaceUseItem", 0L);
        setField("predictedVelocity", new VectorData(new Vector3dm(), VectorData.VectorType.Normal));

        check = spy(newCheck(InventoryD::new));
        doReturn(true).when(check).flag();
        doNothing().when(check).closeInventory();
        doReturn(true).when(check).alert(anyString());
    }

    private <T> T newCheck(Function<GrimPlayer, T> constructor) throws ReflectiveOperationException {
        ConfigManager config = mock(ConfigManager.class);
        when(config.getDoubleElse(anyString(), anyDouble())).thenAnswer(call -> call.getArgument(1));
        when(config.getBooleanElse(anyString(), anyBoolean())).thenAnswer(call -> call.getArgument(1));
        when(config.getIntElse(anyString(), anyInt())).thenAnswer(call -> call.getArgument(1));
        Field field = BaseConfigManager.class.getDeclaredField("config");
        field.setAccessible(true);
        BaseConfigManager manager = GrimAPI.INSTANCE.getConfigManager();
        ConfigManager previous = manager.getConfig();
        try {
            field.set(manager, config);
            return constructor.apply(player);
        } finally {
            field.set(manager, previous);
        }
    }

    private void setField(String name, Object value) throws ReflectiveOperationException {
        Field field = GrimPlayer.class.getField(name);
        field.setAccessible(true);
        field.set(player, value);
    }

    private void completePrediction() {
        PositionUpdate update = mock(PositionUpdate.class);
        when(update.isTeleport()).thenReturn(false);
        check.onPredictionComplete(new PredictionComplete(0, update, true));
    }

    private static VectorData.MoveVectorData input(int forward, int strafe) {
        return new VectorData.MoveVectorData(new Vector3dm(0.1, 0, 0.1), null,
                VectorData.VectorType.InputResult, forward, strafe);
    }

    @Test
    void flagsMovementWhileInventoryOpen() {
        player.hasInventoryOpen = true;
        player.predictedVelocity = input(1, 0);

        completePrediction();

        verify(check, times(1)).flag();
        verify(check).closeInventory();
        verify(check).alert("moving");
    }

    @Test
    void findsInputMovementThroughThePredictionChain() {
        player.hasInventoryOpen = true;
        player.predictedVelocity = new VectorData(new Vector3dm(0.1, 0, 0.1), input(1, 0),
                VectorData.VectorType.BestVelPicked);

        completePrediction();

        verify(check, times(1)).flag();
        verify(check).alert("moving");
    }

    @Test
    void flagsJumpWhileInventoryOpen() {
        player.hasInventoryOpen = true;
        player.predictedVelocity = new VectorData(new Vector3dm(0, 0.42, 0), VectorData.VectorType.Jump);

        completePrediction();

        verify(check, times(1)).flag();
        verify(check).alert("jumping");
    }

    @Test
    void idlePlayerIsRewardedAndNotFlagged() {
        player.hasInventoryOpen = true;
        player.predictedVelocity = input(0, 0);

        completePrediction();

        verify(check, never()).flag();
        verify(check, never()).closeInventory();
        verify(check, never()).alert(anyString());
        verify(check, times(1)).reward();
    }

    @Test
    void closedInventoryIsNotFlagged() {
        player.hasInventoryOpen = false;
        player.predictedVelocity = input(1, 1);

        completePrediction();

        verify(check, never()).flag();
        verify(check, never()).closeInventory();
        verify(check, never()).alert(anyString());
    }

    @Test
    void flagsVehicleMovement() {
        player.hasInventoryOpen = true;
        when(player.inVehicle()).thenReturn(true);
        vehicleData.nextVehicleForward = 1f;

        completePrediction();

        verify(check, times(1)).flag();
        verify(check).alert("moving inVehicle");
        verify(check).closeInventory();
    }

    @Test
    void flagsVehicleJumpAfterTheFirstTick() {
        player.hasInventoryOpen = true;
        when(player.inVehicle()).thenReturn(true);
        vehicleData.pendingJumps.add(mock(ac.grim.grimac.utils.data.IntToObjectPair.class));

        completePrediction();
        verify(check, never()).flag();

        player.hasInventoryOpen = true;
        completePrediction();
        verify(check, times(1)).flag();
        verify(check).alert("jumping inVehicle");
    }
}