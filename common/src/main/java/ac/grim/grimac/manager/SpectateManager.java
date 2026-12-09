package ac.grim.grimac.manager;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.manager.init.ReloadableInitable;
import ac.grim.grimac.manager.init.start.StartableInitable;
import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.math.Location;
import com.github.retrooper.packetevents.protocol.player.GameMode;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerInfo;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class SpectateManager implements StartableInitable, ReloadableInitable {

    private final Map<UUID, PreviousState> spectatingPlayers = new ConcurrentHashMap<>();
    private final Map<UUID, PreviousState> pendingRestores = new ConcurrentHashMap<>();
    private final Set<UUID> hiddenPlayers = ConcurrentHashMap.newKeySet();
    private final Set<String> allowedWorlds = ConcurrentHashMap.newKeySet();

    private boolean checkWorld = false;

    @Override
    public void start() {
        reload();
    }

    @Override
    public void reload() {
        allowedWorlds.clear();
        allowedWorlds.addAll(GrimAPI.INSTANCE.getConfigManager().getConfig().getStringListElse("spectators.allowed-worlds", new ArrayList<>()));
        checkWorld = !(allowedWorlds.isEmpty() || new ArrayList<>(allowedWorlds).get(0).isEmpty());
    }

    public boolean isSpectating(UUID uuid) {
        return spectatingPlayers.containsKey(uuid) || pendingRestores.containsKey(uuid);
    }

    public boolean shouldHidePlayer(GrimPlayer receiver, WrapperPlayServerPlayerInfo.PlayerData playerData) {
        return playerData.getUserProfile() != null
                && playerData.getUserProfile().getUUID() != null
                && shouldHidePlayer(receiver, playerData.getUserProfile().getUUID());
    }

    public boolean shouldHidePlayer(GrimPlayer receiver, UUID uuid) {
        return !Objects.equals(uuid, receiver.uuid) // don't hide to yourself
                && (spectatingPlayers.containsKey(uuid) || hiddenPlayers.contains(uuid)) //hide if you are a spectator
                && !(receiver.uuid != null && (spectatingPlayers.containsKey(receiver.uuid) || hiddenPlayers.contains(receiver.uuid))) // don't hide to other spectators
                && (!checkWorld || (receiver.platformPlayer != null && allowedWorlds.contains(receiver.platformPlayer.getWorld().getName()))); // hide if you are in a specific world
    }

    public boolean enable(PlatformPlayer platformPlayer) {
        UUID uuid = platformPlayer.getUniqueId();
        if (spectatingPlayers.containsKey(uuid)) return false;
        PreviousState pending = pendingRestores.remove(uuid);
        spectatingPlayers.put(uuid, pending != null ? pending : new PreviousState(platformPlayer.getGameMode(), platformPlayer.getLocation()));
        return true;
    }

    public void onLogin(UUID uuid) {
        hiddenPlayers.add(uuid);
    }

    public void restorePending(@NotNull PlatformPlayer platformPlayer) {
        UUID uuid = platformPlayer.getUniqueId();
        PreviousState pendingState = pendingRestores.get(uuid);
        if (pendingState == null) return;

        GrimAPI.INSTANCE.getScheduler().getEntityScheduler().execute(
                platformPlayer,
                GrimAPI.INSTANCE.getGrimPlugin(),
                () -> {
                    if (!platformPlayer.isOnline()) return;
                    if (!pendingRestores.remove(uuid, pendingState)) return;
                    restoreState(pendingState, platformPlayer, true, () -> pendingRestores.putIfAbsent(uuid, pendingState));
                },
                null,
                0
        );
    }

    public void onQuit(UUID uuid) {
        hiddenPlayers.remove(uuid);
        PreviousState previousState = spectatingPlayers.remove(uuid);
        if (previousState != null) {
            pendingRestores.put(uuid, previousState);
        }
    }

    // only call this synchronously
    public void disable(@NotNull PlatformPlayer platformPlayer, boolean teleportBack) {
        UUID uuid = platformPlayer.getUniqueId();
        PreviousState previousState = spectatingPlayers.get(uuid);
        if (previousState == null) {
            previousState = pendingRestores.get(uuid);
        }
        if (previousState != null) {
            restoreState(previousState, platformPlayer, teleportBack, () ->
                    platformPlayer.sendMessage(Component.text("Teleport failed, please try again.", NamedTextColor.RED)));
        }
    }

    private void restoreState(PreviousState previousState, PlatformPlayer platformPlayer, boolean teleportBack, Runnable onTeleportFailure) {
        if (teleportBack && previousState.location.isWorldLoaded()) {
            platformPlayer.teleportAsync(previousState.location).thenAccept(bool -> {
                if (bool) {
                    if (platformPlayer.isOnline()) {
                        onDisable(previousState, platformPlayer);
                    } else {
                        onTeleportFailure.run();
                    }
                } else {
                    onTeleportFailure.run();
                }
            });
        } else {
            onDisable(previousState, platformPlayer);
        }
    }

    private void onDisable(PreviousState previousState, PlatformPlayer platformPlayer) {
        platformPlayer.setGameMode(previousState.gameMode);
        handlePlayerStopSpectating(platformPlayer.getUniqueId());
    }

    public void handlePlayerStopSpectating(UUID uuid) {
        spectatingPlayers.remove(uuid);
        pendingRestores.remove(uuid);
    }

    private record PreviousState(GameMode gameMode, Location location) {}
}
