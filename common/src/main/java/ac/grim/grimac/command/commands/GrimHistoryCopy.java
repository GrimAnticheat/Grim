package ac.grim.grimac.command.commands;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.storage.backend.Backend;
import ac.grim.grimac.api.storage.backend.BackendException;
import ac.grim.grimac.command.BuildableCommand;
import ac.grim.grimac.internal.storage.copy.BackendToBackendCopier;
import ac.grim.grimac.manager.datastore.DataStoreLifecycle;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.sender.Sender;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.anticheat.MessageUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.parser.standard.StringParser;

import java.util.Map;

/** Copies history between configured backends. Live sources cannot be safely wiped. */
public class GrimHistoryCopy implements BuildableCommand {

    @Override
    public void register(CommandManager<Sender> commandManager, CloudPlatformCommandArguments arguments) {
        commandManager.command(
                commandManager.commandBuilder("grim", "grimac")
                        .literal("history")
                        .literal("copy")
                        .permission("grim.history.copy")
                        .required("src", StringParser.stringParser())
                        .required("dst", StringParser.stringParser())
                        .flag(commandManager.flagBuilder("delete")
                                .withDescription(org.incendo.cloud.description.Description.of(
                                        "Disabled while the source may have active writers")))
                        .handler(this::handle)
        );
    }

    void handle(CommandContext<Sender> context) {
        Sender sender = context.sender();
        String srcId = context.get("src");
        String dstId = context.get("dst");
        if (context.flags().hasFlag("delete")) {
            sender.sendMessage(Component.text(
                    "history copy --delete is disabled because live writes could be lost. Run without --delete.",
                    NamedTextColor.RED));
            return;
        }

        DataStoreLifecycle lifecycle = GrimAPI.INSTANCE.getDataStoreLifecycle();
        // Disabled in database.yml, or start() failed — either way there's
        // no backend pool to copy between.
        if (!lifecycle.isLoaded()) {
            sender.sendMessage(MessageUtil.miniMessage("%prefix% &cHistory subsystem not loaded!"));
            return;
        }

        DataStoreLifecycle.MaintenanceAccess access = lifecycle.maintenanceAccess();
        if (access == null) {
            sender.sendMessage(Component.text("Storage is paused. Retry after ownership recovers.", NamedTextColor.RED));
            return;
        }
        Map<String, Backend> backends = access.backends();
        Backend src = backends.get(srcId);
        Backend dst = backends.get(dstId);
        if (src == null) {
            sender.sendMessage(Component.text("Unknown source backend: " + srcId
                    + "  (configured: " + backends.keySet() + ")", NamedTextColor.RED));
            return;
        }
        if (dst == null) {
            sender.sendMessage(Component.text("Unknown destination backend: " + dstId
                    + "  (configured: " + backends.keySet() + ")", NamedTextColor.RED));
            return;
        }
        if (src == dst) {
            sender.sendMessage(Component.text(
                    "Source and destination are the same backend; refusing to copy.", NamedTextColor.RED));
            return;
        }

        if (lifecycle.isHistoryDestinationInUse(dst)) {
            sender.sendMessage(Component.text(
                    "The destination is serving live history. Choose an inactive history destination.", NamedTextColor.RED));
            return;
        }

        if (!lifecycle.scheduleMaintenance(access, () -> copy(sender, access, src, dst))) {
            sender.sendMessage(Component.text("History maintenance is busy or could not be scheduled.", NamedTextColor.YELLOW));
            return;
        }

        logBoth(sender, Component.text()
                .append(Component.text("Copying history ", NamedTextColor.AQUA))
                .append(Component.text(srcId, NamedTextColor.WHITE))
                .append(Component.text(" → ", NamedTextColor.AQUA))
                .append(Component.text(dstId, NamedTextColor.WHITE))
                .build());
    }

    private static void copy(Sender sender, DataStoreLifecycle.MaintenanceAccess access, Backend src, Backend dst) {
        try {
            BackendToBackendCopier copier = new BackendToBackendCopier(src, dst, access.verify());
            BackendToBackendCopier.Result result = copier.run(count -> {
                if (count > 0 && count % 5000 == 0) {
                    logBoth(sender, Component.text("… " + count + " violations copied so far", NamedTextColor.GRAY));
                }
            });
            logBoth(sender, Component.text()
                    .append(Component.text("Copy complete: ", NamedTextColor.GREEN))
                    .append(Component.text(result.players() + " players, "))
                    .append(Component.text(result.sessions() + " sessions, "))
                    .append(Component.text(result.violations() + " violations in "))
                    .append(Component.text(result.elapsedMs() + "ms"))
                    .build());
        } catch (BackendException | RuntimeException e) {
            logBoth(sender, Component.text("Copy failed: " + e.getMessage(), NamedTextColor.RED));
            LogUtil.error("History copy failed via /grim history copy", e);
        }
    }

    private static void logBoth(Sender sender, Component msg) {
        GrimHistory.runOnGlobalThread(() -> {
            sender.sendMessage(msg);
            LogUtil.info(plain(msg));
        });
    }

    private static String plain(Component c) {
        StringBuilder sb = new StringBuilder();
        flatten(c, sb);
        return sb.toString();
    }

    private static void flatten(Component c, StringBuilder sb) {
        if (c instanceof net.kyori.adventure.text.TextComponent tc) sb.append(tc.content());
        for (Component child : c.children()) flatten(child, sb);
    }
}
