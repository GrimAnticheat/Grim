package ac.grim.grimac.platform.bukkit.manager;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.player.GrimPlayer;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;

public final class BukkitItemUseListener implements Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    public void onItemUse(PlayerInteractEvent event) {
        Action action = event.getAction();
        if (event.isAsynchronous() || (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK)
                || !event.hasItem() || event.useItemInHand() == Event.Result.DENY) return;

        Player player = event.getPlayer();
        if (player.getGameMode() == GameMode.SPECTATOR) return;

        GrimPlayer grimPlayer = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(player.getUniqueId());
        // Normal block interactions share RIGHT_CLICK_BLOCK with item use.
        if (grimPlayer != null) grimPlayer.beforeItemUse(player, action == Action.RIGHT_CLICK_AIR);
    }
}
