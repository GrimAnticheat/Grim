package ac.grim.grimac.command.commands;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.plugin.GrimPlugin;
import ac.grim.grimac.internal.storage.backend.BackendRegistryImpl;
import ac.grim.grimac.internal.storage.backend.sqlite.SqliteBackendProvider;
import ac.grim.grimac.manager.config.ConfigManagerFileImpl;
import ac.grim.grimac.manager.datastore.DataStoreLifecycle;
import ac.grim.grimac.manager.datastore.V0Sources;
import ac.grim.grimac.platform.api.PlatformLoader;
import ac.grim.grimac.platform.api.PlatformServer;
import ac.grim.grimac.platform.api.scheduler.PlatformScheduler;
import ac.grim.grimac.platform.api.scheduler.TaskHandle;
import ac.grim.grimac.platform.api.sender.Sender;
import org.incendo.cloud.context.CommandContext;
import org.incendo.cloud.parser.flag.CommandFlag;
import org.incendo.cloud.parser.flag.FlagContext;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class GrimHistoryMigrationTest {

    @ParameterizedTest
    @ValueSource(strings = {"skip", "immediate", "completed", "shutdown"})
    @SuppressWarnings("unchecked")
    void migrateAndDeleteVerifiesTheImportEvenAfterAutomaticStartup(String mode, @TempDir Path dir) throws Exception {
        boolean skip = mode.equals("skip");
        Path source = dir.resolve("violations.sqlite");
        seed(source);
        GrimPlugin plugin = mock(GrimPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        PlatformLoader loader = mock(PlatformLoader.class);
        PlatformServer server = mock(PlatformServer.class);
        when(loader.getPlugin()).thenReturn(plugin);
        when(loader.getPlatformServer()).thenReturn(server);
        when(server.getPlatformImplementationString()).thenReturn("test-server");
        PlatformScheduler scheduler = mock(PlatformScheduler.class, RETURNS_DEEP_STUBS);
        when(loader.getScheduler()).thenReturn(scheduler);
        TaskHandle task = mock(TaskHandle.class);
        when(scheduler.getGlobalRegionScheduler().run(any(), any())).thenAnswer(call -> {
            call.getArgument(1, Runnable.class).run();
            return task;
        });

        BackendRegistryImpl backends = new BackendRegistryImpl();
        backends.register(new SqliteBackendProvider());
        DataStoreLifecycle lifecycle = new DataStoreLifecycle(plugin, backends);
        ConfigManagerFileImpl files = spy(new ConfigManagerFileImpl());
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch allowRead = new CountDownLatch(1);
        boolean pauseStartup = mode.equals("immediate") || mode.equals("shutdown");
        if (pauseStartup) {
            Thread caller = Thread.currentThread();
            doAnswer(call -> {
                if (Thread.currentThread() != caller) {
                    reading.countDown();
                    try {
                        if (!allowRead.await(15, TimeUnit.SECONDS)) throw new IllegalStateException("test timed out");
                    } catch (InterruptedException stopped) {
                        Thread.currentThread().interrupt();
                        return "none";
                    }
                }
                return call.callRealMethod();
            }).when(files).getStringElse(eq("database.migration.source"), anyString());
        }
        Object oldLoader = replace(GrimAPI.INSTANCE, "loader", loader);
        Object oldLifecycle = replace(GrimAPI.INSTANCE, "dataStoreLifecycle", lifecycle);
        Object oldConfig = replace(GrimAPI.INSTANCE.getConfigManager(), "config", files);
        try {
            Files.writeString(dir.resolve("database.yml"),
                    "config-version: 2\nconfig-flavor: V2\ndatabase:\n  migration:\n    skip: " + skip + "\n");
            files.reload();
            lifecycle.start();
            assertTrue(lifecycle.isLoaded());
            assertEquals(skip, lifecycle.config().migration().skip());
            assertEquals(7, sourceTables(source));
            Path target = dir.resolve("data/history.v1.db");
            if (mode.equals("completed")) awaitMaintenance(lifecycle);
            if (pauseStartup) assertTrue(reading.await(10, TimeUnit.SECONDS));
            assertEquals(mode.equals("completed") ? 1001 : 0, count(target, "SELECT count(*) FROM grim_violations"));
            CommandContext<Sender> ctx = mock(CommandContext.class);
            when(ctx.sender()).thenReturn(mock(Sender.class));
            FlagContext flags = FlagContext.create();
            flags.addPresenceFlag(CommandFlag.<Sender>builder("delete").build());
            when(ctx.flags()).thenReturn(flags);
            new GrimHistoryMigrate().handle(ctx);
            if (pauseStartup) assertFalse(lifecycle.scheduleMaintenance(lifecycle.maintenanceAccess(), () -> {}));
            if (mode.equals("shutdown")) {
                ExecutorService worker = maintenanceWorker(lifecycle);
                lifecycle.stop();
                assertTrue(worker.isTerminated());
                assertEquals(7, sourceTables(source));
                assertEquals(0, count(target, "SELECT count(*) FROM grim_violations"));
                return;
            }
            allowRead.countDown();
            awaitMaintenance(lifecycle);
            assertEquals(1001, count(target, "SELECT count(*) FROM grim_violations"));
            assertEquals(2, count(target, "SELECT count(DISTINCT player_uuid) FROM grim_violations"));
            assertEquals(0, sourceTables(source));
            assertEquals(1, count(source, "SELECT count(*) FROM unrelated"));
        } finally {
            allowRead.countDown();
            lifecycle.stop();
            replace(GrimAPI.INSTANCE.getConfigManager(), "config", oldConfig);
            replace(GrimAPI.INSTANCE, "dataStoreLifecycle", oldLifecycle);
            replace(GrimAPI.INSTANCE, "loader", oldLoader);
        }
    }

    private static void awaitMaintenance(DataStoreLifecycle lifecycle) throws Exception {
        maintenanceWorker(lifecycle).submit(() -> {}).get(20, TimeUnit.SECONDS);
    }

    private static ExecutorService maintenanceWorker(DataStoreLifecycle lifecycle) throws Exception {
        Field worker = DataStoreLifecycle.class.getDeclaredField("maintenanceWorker");
        worker.setAccessible(true);
        return (ExecutorService) worker.get(lifecycle);
    }

    @ParameterizedTest
    @ValueSource(strings = {"MYSQL", "POSTGRESQL"})
    void legacySourceSurvivesRoutingTheDestinationToSqlite(String type, @TempDir Path dir) throws Exception {
        GrimPlugin plugin = mock(GrimPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        PlatformLoader loader = mock(PlatformLoader.class);
        when(loader.getPlugin()).thenReturn(plugin);
        Object oldLoader = replace(GrimAPI.INSTANCE, "loader", loader);
        try {
            String sample = UUID.randomUUID().toString();
            Files.writeString(dir.resolve("config.yml"), """
                    config-version: 9
                    config-flavor: V2
                    history:
                      database:
                        type: %s
                        host: localhost
                        port: 4321
                        database: previous
                        username: history_reader
                        password: "%s"
                    """.formatted(type, sample));
            ConfigManagerFileImpl files = new ConfigManagerFileImpl();
            files.reload();
            Path database = dir.resolve("database.yml");
            String upgraded = Files.readString(database);
            assertFalse(upgraded.contains(sample));
            Files.writeString(database, upgraded.replaceAll("(?m)^(    (?:session|violation|setting|player-identity): )\\S+", "$1sqlite"));
            files.reload();
            assertEquals("sqlite", files.getStringElse("database.routing.violation", ""));
            V0Sources.V0Source source = V0Sources.detect(dir, files);
            assertNotNull(source);
            assertEquals("jdbc:" + type.toLowerCase(Locale.ROOT) + "://localhost:4321/previous", source.jdbcUrl());
            assertEquals("history_reader", source.username());
            assertTrue(sample.equals(source.password()));
            String backend = type.equals("MYSQL") ? "mysql" : "postgres";
            Path settings = dir.resolve("databases/" + backend + ".yml");
            String replacement = UUID.randomUUID().toString();
            Files.writeString(settings, Files.readString(settings).replace(sample, replacement));
            files.reload();
            assertTrue(replacement.equals(V0Sources.detect(dir, files).password()));
        } finally {
            replace(GrimAPI.INSTANCE, "loader", oldLoader);
        }
    }

    private static Object replace(Object instance, String name, Object next) throws Exception {
        Field field = instance.getClass().getDeclaredField(name);
        field.setAccessible(true);
        Object old = field.get(instance);
        field.set(instance, next);
        return old;
    }

    private static int sourceTables(Path path) throws Exception {
        return count(path, "SELECT count(*) FROM sqlite_master WHERE type='table' AND name LIKE 'grim_history_%'");
    }

    private static int count(Path path, String query) throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + path);
             Statement stmt = db.createStatement(); ResultSet result = stmt.executeQuery(query)) {
            assertTrue(result.next());
            return result.getInt(1);
        }
    }

    private static void seed(Path source) throws Exception {
        try (Connection db = DriverManager.getConnection("jdbc:sqlite:" + source); Statement stmt = db.createStatement()) {
            stmt.execute("CREATE TABLE unrelated AS SELECT 1");
            for (String column : List.of("server_name", "check_name_string", "grim_version_string",
                    "client_brand_string", "client_version_string", "server_version_string")) {
                String table = column.replace("grim_", "").replace("_string", "").replace("server_name", "server") + "s";
                stmt.execute("CREATE TABLE grim_history_" + table + " AS SELECT 1 AS id, 'example' AS " + column);
            }
            stmt.execute("""
                    CREATE TABLE grim_history_violations AS
                    WITH RECURSIVE seq(id) AS (SELECT 1 UNION ALL SELECT id+1 FROM seq WHERE id < 1001)
                    SELECT id, 1 AS server_id, CASE WHEN id=1 THEN X'01010101010101010101010101010101'
                        ELSE zeroblob(16) END AS uuid, 1 AS check_name_id, 'flag' AS verbose, 1 AS vl,
                        10000+id AS created_at, 1 AS grim_version_id, 1 AS client_brand_id,
                        1 AS client_version_id, 1 AS server_version_id FROM seq
                    """);
        }
    }
}
