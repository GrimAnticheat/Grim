package ac.grim.grimac.manager.datastore;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.plugin.GrimPlugin;
import ac.grim.grimac.api.storage.config.DataStoreConfig;
import ac.grim.grimac.internal.storage.backend.BackendRegistryImpl;
import ac.grim.grimac.internal.storage.backend.sqlite.SqliteBackendProvider;
import ac.grim.grimac.manager.config.ConfigManagerFileImpl;
import ac.grim.grimac.platform.api.PlatformLoader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class BlobConfigTest {
    @Test
    void fileRetentionRequiresAnUpdatedDatabaseFile(@TempDir Path dir) throws Exception {
        GrimPlugin plugin = mock(GrimPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        PlatformLoader loader = mock(PlatformLoader.class);
        when(loader.getPlugin()).thenReturn(plugin);
        Field field = GrimAPI.class.getDeclaredField("loader");
        field.setAccessible(true);
        Object previous = field.get(GrimAPI.INSTANCE);
        try {
            field.set(GrimAPI.INSTANCE, loader);
            BackendRegistryImpl backends = new BackendRegistryImpl();
            backends.register(new SqliteBackendProvider());
            ConfigManagerFileImpl files = new ConfigManagerFileImpl();
            DataStoreConfigBuilder builder = new DataStoreConfigBuilder(backends, dir, files);
            Path database = dir.resolve("database.yml");
            String rules = """
                    database:
                      retention:
                        enabled: true
                        blob:
                          enabled: true
                          max-age-days: 7
                    """;
            // The updater deliberately leaves files from another config flavor unchanged.
            Files.writeString(database, rules + "config-flavor: V3\nconfig-version: 3\n");
            files.reload();
            assertTrue(builder.retentionEnabled());
            assertFalse(builder.build().blobRetention().enabled());
            Files.writeString(database, rules);
            files.reload();
            assertFalse(builder.build().blobRetention().enabled());
            for (String version : new String[]{"2", "\"2\""}) {
                Files.writeString(database, rules + "config-flavor: V2\nconfig-version: " + version + "\n");
                files.reload();
                assertTrue(builder.build().blobRetention().enabled(), version);
            }
        } finally {
            field.set(GrimAPI.INSTANCE, previous);
        }
    }

    @Test
    void blobsAreIndependentOfTheDatabaseProvider(@TempDir Path dir) {
        ConfigManager config = mock(ConfigManager.class, invocation -> invocation.getArgument(1));
        BackendRegistryImpl backends = new BackendRegistryImpl();
        backends.register(new SqliteBackendProvider());
        DataStoreConfigBuilder builder = new DataStoreConfigBuilder(backends, dir, config);
        doReturn(Map.of("violation", "sqlite", "blob", "file")).when(config).getMapElse(eq("database.routing"), anyMap());
        DataStoreConfig defaults = builder.build();
        assertEquals(Set.of("sqlite"), defaults.backends().keySet());
        assertEquals("file", defaults.blobBackend());
        assertFalse(builder.retentionEnabled());
        assertFalse(defaults.blobRetention().enabled());
        doReturn("none").when(config).getStringElse(eq("database.routing.blob"), anyString());
        assertNull(builder.build().blobBackend());
        doReturn("unknown").when(config).getStringElse(eq("database.routing.blob"), anyString());
        assertThrows(IllegalArgumentException.class, builder::build);
    }
}
