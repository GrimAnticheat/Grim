package ac.grim.grimac.manager.config.update;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.yaml.snakeyaml.Yaml;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BlobRetentionMigrationTest {
    @Test
    void upgradingKeepsExplicitOptOutAndDoesNotActivateAnOldBlobRule(@TempDir Path directory) throws Exception {
        Path config = directory.resolve("database.yml");
        Files.writeString(config, """
                database:
                  routing:
                    blob: none
                  retention:
                    enabled: true
                    blob:
                      enabled: true
                      max-age-days: 12
                config-flavor: V2
                config-version: 1
                """);
        ConfigUpdater updater = new ConfigUpdater(GrimConfigSpecs.class, Logger.getAnonymousLogger());
        updater.update(config.toFile(), GrimConfigSpecs.database());
        String updated = Files.readString(config);
        assertTrue(updated.contains("blob: none"), updated);
        String expectedContains = "    blob:\n      enabled: false\n      max-age-days: 12";
        assertTrue(updated.contains(expectedContains)
                || updated.contains(expectedContains.replace("\n", "\r\n"))
                || updated.contains(expectedContains.replace("\n", "\r")), updated);
        assertTrue(updated.contains("config-version: 2"), updated);
    }

    @Test
    void upgradingPartialMapsKeepsOnlyPreviouslyActiveRoutesAndRules(@TempDir Path directory) throws Exception {
        Path config = directory.resolve("database.yml");
        Files.writeString(config, """
                database:
                  routing:
                    session: sqlite
                    violation: sqlite
                  retention:
                    enabled: true
                    session:
                      max-age-days: 10
                config-flavor: V2
                config-version: 1
                """);
        new ConfigUpdater(GrimConfigSpecs.class, Logger.getAnonymousLogger()).update(config.toFile(), GrimConfigSpecs.database());
        Map<String, Object> root = new Yaml().load(Files.readString(config));
        Map<?, ?> database = (Map<?, ?>) root.get("database");
        Map<?, ?> routing = (Map<?, ?>) database.get("routing");
        assertEquals("sqlite", routing.get("session"));
        assertEquals("sqlite", routing.get("violation"));
        assertEquals("none", routing.get("player-identity"));
        assertEquals("none", routing.get("setting"));
        Map<?, ?> retention = (Map<?, ?>) database.get("retention");
        assertEquals(true, retention.get("enabled"));
        assertEquals(Map.of("enabled", true, "max-age-days", 10), retention.get("session"));
        assertEquals(false, ((Map<?, ?>) retention.get("violation")).get("enabled"));
    }
}
