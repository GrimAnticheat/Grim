package ac.grim.grimac.manager.config.update;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ModernCombatConfigUpgradeTest {
    private static final Set<String> SECTIONS = Set.of("IllegalFastSwapBack", "TriggerBot", "AutoClicker", "AimAssist",
            "AngleRetentionFailure", "AutoShieldBreaker", "StunSlam", "AutoJumpReset", "CombatML", "ml");

    @ParameterizedTest
    @ValueSource(strings = {"de", "en", "es", "fr", "it", "ja", "nl", "pl", "pt", "ro", "ru", "tr", "zh"})
    void upgradingFromVersionElevenAddsDefaultsAndKeepsChanges(String language, @TempDir Path directory) throws Exception {
        String bundled;
        try (InputStream stream = GrimConfigSpecs.class.getResourceAsStream("/config/" + language + ".yml")) {
            bundled = new String(stream.readAllBytes(), StandardCharsets.UTF_8).replace("\r\n", "\n");
        }
        String old = bundled.replaceFirst("(?m)^IllegalFastSwapBack:\\n(?:(?!ml:).*\\n)+", "")
                .replaceFirst("(?m)^ml:\\n(?:(?!Reach:).*\\n)+", "")
                .replaceFirst("(?m)^config-version: 12", "config-version: 11")
                .replaceFirst("(?m)^experimental-checks: false", "experimental-checks: true");
        Map<String, Object> before = new Yaml().load(old);
        assertEquals(11, before.get("config-version"));
        for (String section : SECTIONS) assertEquals(false, before.containsKey(section), section);

        Path config = directory.resolve("config.yml");
        Files.writeString(config, old);
        new ConfigUpdater(GrimConfigSpecs.class, Logger.getAnonymousLogger()).updateAll(Map.of(config.toFile(), GrimConfigSpecs.mainConfig()), language);

        Map<String, Object> after = new Yaml().load(Files.readString(config));
        assertEquals(12, after.get("config-version"));
        assertEquals(true, after.get("experimental-checks"));
        assertEquals(Map.of("max-swap-ms", 5, "skip-if-packet-gap-over-ms", 75, "sample-size", 10, "min-fast-swaps", 6),
                after.get("IllegalFastSwapBack"));
        for (String section : SECTIONS) assertEquals(new Yaml().<Map<String, Object>>load(bundled).get(section), after.get(section));
        after.keySet().removeAll(SECTIONS);
        after.remove("config-version");
        before.remove("config-version");
        assertEquals(before, after);
    }
}
