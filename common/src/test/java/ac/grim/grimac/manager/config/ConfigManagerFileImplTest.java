package ac.grim.grimac.manager.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigManagerFileImplTest {

    @Test
    void addsMissingPunishmentGroups() {
        String input = """
                Punishments:
                  Reach:
                    remove-violations-after: 450
                    checks:
                      - "Reach"
                    commands:
                      - "1:1 [log]"
                """;

        String output = ConfigManagerFileImpl.ensureMissingPunishmentGroups(input);

        assertTrue(output.contains("  WallHit:\n"));
        assertTrue(output.contains("      - \"WallHit\"\n"));
        assertTrue(output.contains("  EntityPierce:\n"));
        assertTrue(output.contains("      - \"EntityPierce\"\n"));
        assertTrue(output.contains("  Inventory:\n"));
        assertTrue(output.contains("      - \"Inventory\"\n"));
        assertTrue(output.contains("  Reach:\n"));
    }

    @Test
    void doesNotDuplicateExistingGroups() {
        String input = """
                Punishments:
                  WallHit:
                    remove-violations-after: 1
                    checks:
                      - "WallHit"
                    commands:
                      - "1:1 [alert]"
                  EntityPierce:
                    remove-violations-after: 1
                    checks:
                      - "EntityPierce"
                    commands:
                      - "1:1 [alert]"
                  Inventory:
                    remove-violations-after: 1
                    checks:
                      - "Inventory"
                    commands:
                      - "1:1 [alert]"
                """;

        assertEquals(input, ConfigManagerFileImpl.ensureMissingPunishmentGroups(input));
    }

    @Test
    void preservesCrlfLineEndings() {
        String input = "Punishments:\r\n  Reach:\r\n    checks:\r\n      - \"Reach\"\r\n";

        String output = ConfigManagerFileImpl.ensureMissingPunishmentGroups(input);

        assertTrue(output.contains("  WallHit:\r\n"));
        assertTrue(output.contains("  EntityPierce:\r\n"));
        assertTrue(output.contains("  Inventory:\r\n"));
        assertFalse(output.replace("\r\n", "").contains("\n"));
    }

    @Test
    void ignoresNonPunishmentYaml() {
        String input = """
                alerts:
                  print-to-console: true
                """;

        assertEquals(input, ConfigManagerFileImpl.ensureMissingPunishmentGroups(input));
    }
}