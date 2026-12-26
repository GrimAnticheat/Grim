package ac.grim.grimac.platform.bukkit.manager;

import ac.grim.grimac.platform.api.command.PlayerSelector;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.sender.Sender;
import ac.grim.grimac.platform.bukkit.command.BukkitPlayerSelectorAdapter;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.incendo.cloud.bukkit.BukkitCommandContextKeys;
import org.incendo.cloud.bukkit.data.SinglePlayerSelector;
import org.incendo.cloud.bukkit.parser.PlayerParser;
import org.incendo.cloud.bukkit.parser.selector.SinglePlayerSelectorParser;
import org.incendo.cloud.parser.ParserDescriptor;
import org.incendo.cloud.suggestion.Suggestion;
import org.incendo.cloud.suggestion.SuggestionProvider;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.CompletableFuture;

public class BukkitCloudPlatformCommandArguments implements CloudPlatformCommandArguments {

    /**
     * Cloud needs a class for Brigadier and selectors that 26.4 doesn't have anymore, see
     * <a href="https://github.com/Incendo/cloud-minecraft/issues/176">cloud-minecraft#176</a>
     */
    public static boolean supportsBrigadier() {
        return PacketEvents.getAPI().getServerManager().getVersion().isOlderThan(ServerVersion.V_26_4);
    }

    @Override
    public ParserDescriptor<Sender, PlayerSelector> singlePlayerSelectorParser() {
        if (!supportsBrigadier()) {
            // Only takes names, no selectors like @p
            ParserDescriptor<Sender, Player> descriptor = PlayerParser.playerParser();
            return ParserDescriptor.of(
                    descriptor.parser().mapSuccess((context, player) -> CompletableFuture.completedFuture(
                            new BukkitPlayerSelectorAdapter(player, player.getName())
                    )),
                    PlayerSelector.class
            );
        }

        ParserDescriptor<Sender, SinglePlayerSelector> descriptor = SinglePlayerSelectorParser.singlePlayerSelectorParser();
        return ParserDescriptor.of(
                descriptor.parser().mapSuccess((context, selector) -> CompletableFuture.completedFuture(
                        new BukkitPlayerSelectorAdapter(selector.single(), selector.inputString())
                )),
                PlayerSelector.class
        );
    }

    @Override
    public SuggestionProvider<Sender> onlinePlayerSuggestions() {
        return (context, input) -> {
            Collection<? extends Player> players = Bukkit.getOnlinePlayers();
            List<Suggestion> suggestions = new ArrayList<>(players.size());

            Player sender = context.get(BukkitCommandContextKeys.BUKKIT_COMMAND_SENDER) instanceof Player player ? player : null;

            for (Player player : players) {
                if (sender == null || sender.canSee(player)) {
                    suggestions.add(Suggestion.suggestion(player.getName()));
                }
            }

            return CompletableFuture.completedFuture(suggestions);
        };
    }
}
