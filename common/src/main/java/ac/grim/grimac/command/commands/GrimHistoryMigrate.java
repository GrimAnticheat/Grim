package ac.grim.grimac.command.commands;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.storage.backend.BackendException;
import ac.grim.grimac.api.storage.config.DataStoreConfig;
import ac.grim.grimac.command.BuildableCommand;
import ac.grim.grimac.internal.storage.backend.sqlite.v2.SqliteBackend;
import ac.grim.grimac.internal.storage.migrate.LegacyMigrator;
import ac.grim.grimac.internal.storage.migrate.V0Reader;
import ac.grim.grimac.manager.datastore.ClientVersionResolver;
import ac.grim.grimac.manager.datastore.DataStoreLifecycle;
import ac.grim.grimac.manager.datastore.V0Sources;
import ac.grim.grimac.platform.api.manager.cloud.CloudPlatformCommandArguments;
import ac.grim.grimac.platform.api.sender.Sender;
import ac.grim.grimac.utils.anticheat.LogUtil;
import ac.grim.grimac.utils.anticheat.MessageUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.incendo.cloud.CommandManager;
import org.incendo.cloud.context.CommandContext;

import java.util.logging.Logger;

/** Migrates the legacy SQL tables. Cleanup requires a locked comparison against the live SQLite destination. */
public class GrimHistoryMigrate implements BuildableCommand {

    @Override
    public void register(CommandManager<Sender> commandManager, CloudPlatformCommandArguments arguments) {
        commandManager.command(
                commandManager.commandBuilder("grim", "grimac")
                        .literal("history")
                        .literal("migrate")
                        .permission("grim.history.migrate")
                        .flag(commandManager.flagBuilder("delete")
                                .withDescription(org.incendo.cloud.description.Description.of(
                                        "Verify every imported row and remove the legacy tables")))
                        .handler(this::handle)
        );
    }

    void handle(CommandContext<Sender> context) {
        Sender sender = context.sender();
        boolean delete = context.flags().hasFlag("delete");

        DataStoreLifecycle lifecycle = GrimAPI.INSTANCE.getDataStoreLifecycle();
        // isEnabled() is false when database.yml sets enabled=false;
        // isLoaded() is false when start() caught an init failure. Surface
        // each separately so the operator sees why the command won't run.
        if (!lifecycle.isEnabled()) {
            sender.sendMessage(MessageUtil.miniMessage("%prefix% &cHistory subsystem is disabled!"));
            return;
        }
        if (!lifecycle.isLoaded()) {
            sender.sendMessage(MessageUtil.miniMessage("%prefix% &cHistory subsystem failed to load!"));
            return;
        }

        DataStoreLifecycle.MaintenanceAccess access = lifecycle.maintenanceAccess();
        DataStoreConfig config = lifecycle.config();
        if (access == null || config == null) {
            sender.sendMessage(Component.text("Storage is paused. Retry after ownership recovers.", NamedTextColor.RED));
            return;
        }
        SqliteBackend target = lifecycle.legacyMigrationTarget(access);
        if (target == null) {
            sender.sendMessage(Component.text(
                    "Legacy migration needs SQLite for violations, sessions and player identities.", NamedTextColor.RED));
            return;
        }
        V0Sources.V0Source source = V0Sources.detect(
                GrimAPI.INSTANCE.getGrimPlugin().getDataFolder().toPath(),
                GrimAPI.INSTANCE.getConfigManager().getConfig());
        if (source == null) {
            sender.sendMessage(Component.text("No legacy source detected.", NamedTextColor.YELLOW));
            return;
        }
        long gapMs = config.session().gapMs();
        if (!lifecycle.scheduleMaintenance(access,
                () -> migrate(sender, source, target, access, gapMs, delete))) {
            sender.sendMessage(Component.text("History maintenance is busy or could not be scheduled.", NamedTextColor.YELLOW));
            return;
        }
        sender.sendMessage(Component.text("Legacy migration scheduled.", NamedTextColor.AQUA));
    }

    private static void migrate(Sender sender, V0Sources.V0Source source, SqliteBackend target,
                                DataStoreLifecycle.MaintenanceAccess access, long gapMs, boolean delete) {
        try {
            access.verify().run();
            V0Reader reader = new V0Reader(source.jdbcUrl(), source.username(), source.password());
            LegacyMigrator migrator = new LegacyMigrator(reader, target, access.checks(),
                    ClientVersionResolver::legacyStringToPvn, gapMs, Logger.getLogger("grim-history-migrate"));
            LegacyMigrator.Result result = migrator.run(count -> {
                if (count > 0 && count % 5000 == 0) {
                    logBoth(sender, Component.text(count + " violations migrated so far", NamedTextColor.GRAY));
                }
            }, access.verify(), delete);
            logBoth(sender, Component.text("Migration complete. " + result.sessionsWritten() + " sessions, "
                    + result.violationsWritten() + " violations processed. "
                    + (delete ? "Verified " + result.rowsVerified() + " legacy violations and removed the old tables."
                            : "Legacy tables retained."), NamedTextColor.GREEN));
        } catch (BackendException | RuntimeException e) {
            logBoth(sender, Component.text("Migration failed. " + e.getMessage(), NamedTextColor.RED));
            LogUtil.error("Legacy migration failed via /grim history migrate", e);
        }
    }

    private static void logBoth(Sender sender, Component msg) {
        GrimHistory.runOnGlobalThread(() -> sender.sendMessage(msg));
        // Console log in plain text so operators still see progress if the
        // command channel (RCON connection) closes mid-run.
        LogUtil.info(plain(msg));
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
