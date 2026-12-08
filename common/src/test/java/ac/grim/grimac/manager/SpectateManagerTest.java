package ac.grim.grimac.manager;

import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.platform.api.world.PlatformWorld;
import ac.grim.grimac.utils.math.Location;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SpectateManagerTest {

    @Test
    void disconnectPreservesSavedStateForStopSpectating() {
        SpectateManager manager = new SpectateManager();
        UUID uuid = UUID.randomUUID();
        PlatformWorld world = mock(PlatformWorld.class);
        when(world.isLoaded()).thenReturn(true);
        Location originalLocation = new Location(world, 10, 64, -20, 0, 0);

        PlatformPlayer initialPlayer = mock(PlatformPlayer.class);
        when(initialPlayer.getUniqueId()).thenReturn(uuid);
        when(initialPlayer.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(initialPlayer.getLocation()).thenReturn(originalLocation);

        assertTrue(manager.enable(initialPlayer));
        assertTrue(manager.isSpectating(uuid));

        manager.onQuit(uuid);
        assertTrue(manager.isSpectating(uuid));

        PlatformPlayer reconnectedPlayer = mock(PlatformPlayer.class);
        when(reconnectedPlayer.getUniqueId()).thenReturn(uuid);
        when(reconnectedPlayer.isOnline()).thenReturn(true);
        when(reconnectedPlayer.teleportAsync(originalLocation)).thenReturn(CompletableFuture.completedFuture(true));

        manager.disable(reconnectedPlayer, true);

        verify(reconnectedPlayer).teleportAsync(originalLocation);
        verify(reconnectedPlayer).setGameMode(GameMode.SURVIVAL);
        assertFalse(manager.isSpectating(uuid));
    }

    @Test
    void reSpectatingAfterDisconnectPreservesOriginalGameModeAndLocation() {
        SpectateManager manager = new SpectateManager();
        UUID uuid = UUID.randomUUID();
        PlatformWorld world = mock(PlatformWorld.class);
        when(world.isLoaded()).thenReturn(true);
        Location originalLocation = new Location(world, 5, 70, 5, 0, 0);
        Location spectateLocation = new Location(world, 100, 80, 100, 0, 0);

        PlatformPlayer initialPlayer = mock(PlatformPlayer.class);
        when(initialPlayer.getUniqueId()).thenReturn(uuid);
        when(initialPlayer.getGameMode()).thenReturn(GameMode.ADVENTURE);
        when(initialPlayer.getLocation()).thenReturn(originalLocation);

        assertTrue(manager.enable(initialPlayer));
        manager.onQuit(uuid);

        PlatformPlayer reconnectedPlayer = mock(PlatformPlayer.class);
        when(reconnectedPlayer.getUniqueId()).thenReturn(uuid);
        when(reconnectedPlayer.getGameMode()).thenReturn(GameMode.SPECTATOR);
        when(reconnectedPlayer.getLocation()).thenReturn(spectateLocation);
        when(reconnectedPlayer.isOnline()).thenReturn(true);
        when(reconnectedPlayer.teleportAsync(originalLocation)).thenReturn(CompletableFuture.completedFuture(true));

        assertTrue(manager.enable(reconnectedPlayer));
        manager.disable(reconnectedPlayer, true);

        verify(reconnectedPlayer).teleportAsync(originalLocation);
        verify(reconnectedPlayer).setGameMode(GameMode.ADVENTURE);
        assertFalse(manager.isSpectating(uuid));
    }

    @Test
    void stopSpectatingClearsPendingRestore() {
        SpectateManager manager = new SpectateManager();
        UUID uuid = UUID.randomUUID();
        PlatformPlayer player = mock(PlatformPlayer.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getLocation()).thenReturn(new Location(null, 0, 64, 0, 0, 0));

        assertTrue(manager.enable(player));
        manager.onQuit(uuid);
        assertTrue(manager.isSpectating(uuid));

        manager.handlePlayerStopSpectating(uuid);
        assertFalse(manager.isSpectating(uuid));
    }
}
