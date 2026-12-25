package ac.grim.grimac.command.commands;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.command.BuildableCommand;
import ac.grim.grimac.ml.CombatModel;
import ac.grim.grimac.ml.CombatRecorder;
import ac.grim.grimac.ml.MlManager;
import ac.grim.grimac.ml.RecordingLabel;
import ac.grim.grimac.ml.RecordingStore;
import ac.grim.grimac.platform.api.command.PlayerSelector;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.player.PlatformPlayer;
import ac.grim.grimac.platform.api.sender.Sender;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.anticheat.MessageUtil;
import org.incendo.cloud.Command;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.parser.standard.StringParser;
import org.incendo.cloud.suggestion.SuggestionProvider;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

public class GrimMl implements BuildableCommand {
    private static final Pattern CHEAT_TYPE = Pattern.compile("[a-z0-9_-]{1,32}");
    private static final SuggestionProvider<Sender> LABELS = SuggestionProvider.suggestingStrings("legit", "cheat");

    @Override
    public void register(CommandManager<Sender> commandManager, CloudPlatformCommandArguments arguments) {
        Command.Builder<Sender> ml = commandManager.commandBuilder("grim", "grimac").literal("ml");
        commandManager.command(ml.literal("record")
                .permission("grim.ml.record")
                .required("target", arguments.singlePlayerSelectorParser())
                .required("label", StringParser.stringParser(), LABELS)
                .optional("cheat-type", StringParser.stringParser())
                .handler(this::handleRecord));
        commandManager.command(ml.literal("stop")
                .permission("grim.ml.stop")
                .optional("target", arguments.singlePlayerSelectorParser())
                .handler(this::handleStop));
        commandManager.command(ml.literal("label")
                .permission("grim.ml.label")
                .required("id", StringParser.stringParser())
                .required("label", StringParser.stringParser(), LABELS)
                .optional("cheat-type", StringParser.stringParser())
                .handler(this::handleLabel));
        commandManager.command(ml.literal("status")
                .permission("grim.ml.status")
                .handler(this::handleStatus));
    }

    private void handleRecord(@NotNull CommandContext<Sender> context) {
        Sender sender = context.sender();
        if (getStore(sender) == null) return;
        RecordingLabel label = parseLabel(context);
        String cheatType = context.getOrDefault("cheat-type", null);
        if (label == null || !isValid(label, cheatType)) {
            send(sender, "ml-invalid-label");
            return;
        }
        GrimPlayer target = getTarget(sender, context.get("target"));
        if (target == null) return;

        target.runSafely(() -> {
            String id = target.checkManager.get(CombatRecorder.class).startManual(label, cheatType);
            if (id == null) {
                send(sender, "ml-record-failed");
            } else {
                send(sender, "ml-record-started", "%id%", id, "%target%", target.getName());
            }
        });
    }

    private void handleStop(@NotNull CommandContext<Sender> context) {
        Sender sender = context.sender();
        if (getStore(sender) == null) return;
        PlayerSelector selector = context.getOrDefault("target", null);
        if (selector == null) {
            for (GrimPlayer player : GrimAPI.INSTANCE.getPlayerDataManager().getEntries()) {
                player.runSafely(() -> player.checkManager.get(CombatRecorder.class).stop());
            }
            send(sender, "ml-stopped");
            return;
        }
        GrimPlayer target = getTarget(sender, selector);
        if (target == null) return;
        target.runSafely(() -> send(sender, target.checkManager.get(CombatRecorder.class).stop() ? "ml-stopped" : "ml-not-recording"));
    }

    private void handleLabel(@NotNull CommandContext<Sender> context) {
        Sender sender = context.sender();
        RecordingStore store = getStore(sender);
        if (store == null) return;
        RecordingLabel label = parseLabel(context);
        String cheatType = context.getOrDefault("cheat-type", null);
        if (label == null || !isValid(label, cheatType)) {
            send(sender, "ml-invalid-label");
            return;
        }
        String id = context.get("id");
        store.label(id, label, cheatType).thenAccept(saved -> {
            if (saved) {
                send(sender, "ml-labelled", "%id%", id, "%label%", label.name().toLowerCase(Locale.ROOT));
            } else {
                send(sender, "ml-unknown-recording");
            }
        });
    }

    private void handleStatus(@NotNull CommandContext<Sender> context) {
        Sender sender = context.sender();
        MlManager manager = GrimAPI.INSTANCE.getMlManager();
        CombatModel model = manager.getModel();
        if (model == null) {
            send(sender, "ml-model-missing");
        } else {
            send(sender, "ml-model-loaded", "%id%", model.version(), "%dropped%", Long.toString(manager.getDroppedScores()));
        }
        RecordingStore store = getStore(sender);
        if (store == null) return;
        RecordingStore.Status status = store.status();
        send(sender, "ml-status",
                "%active%", Integer.toString(store.activeCount()),
                "%saved%", Integer.toString(status.saved()),
                "%unreviewed%", Integer.toString(status.unreviewed()),
                "%megabytes%", String.format(Locale.ROOT, "%.1f", status.bytes() / 1024.0 / 1024.0),
                "%dropped%", Long.toString(store.droppedWindows()));
        for (Map.Entry<String, String> recent : manager.getRecentPlayers().entrySet()) {
            send(sender, store.isActive(recent.getKey()) ? "ml-status-active" : "ml-status-recent",
                    "%id%", recent.getKey(), "%target%", recent.getValue());
        }
    }

    private static @Nullable RecordingLabel parseLabel(CommandContext<Sender> context) {
        return switch (context.<String>get("label").toLowerCase(Locale.ROOT)) {
            case "legit" -> RecordingLabel.LEGIT;
            case "cheat" -> RecordingLabel.CHEAT;
            default -> null;
        };
    }

    private static boolean isValid(RecordingLabel label, @Nullable String cheatType) {
        return cheatType == null || label == RecordingLabel.CHEAT && CHEAT_TYPE.matcher(cheatType).matches();
    }

    private static @Nullable RecordingStore getStore(Sender sender) {
        RecordingStore store = GrimAPI.INSTANCE.getMlManager().getStore();
        if (store == null) send(sender, "ml-disabled");
        return store;
    }

    private static @Nullable GrimPlayer getTarget(Sender sender, PlayerSelector selector) {
        PlatformPlayer platformPlayer = selector.getSinglePlayer().getPlatformPlayer();
        if (platformPlayer == null || platformPlayer.isExternalPlayer()) {
            sender.sendMessage(MessageUtil.getParsedComponent(sender, "player-not-this-server", "%prefix% &cThis player isn't on this server!"));
            return null;
        }
        GrimPlayer player = GrimAPI.INSTANCE.getPlayerDataManager().getPlayer(platformPlayer.getUniqueId());
        if (player == null) {
            sender.sendMessage(MessageUtil.getParsedComponent(sender, "player-not-found", "%prefix% &cPlayer is exempt or offline!"));
        }
        return player;
    }

    private static void send(Sender sender, String key, String... replacements) {
        String message = GrimAPI.INSTANCE.getConfigManager().getConfig().getStringElse(key, key);
        for (int i = 0; i < replacements.length; i += 2) {
            message = message.replace(replacements[i], replacements[i + 1]);
        }
        sender.sendMessage(MessageUtil.miniMessage(message));
    }
}
