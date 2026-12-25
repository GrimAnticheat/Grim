package ac.grim.grimac.manager;

import ac.grim.grimac.api.AbstractCheck;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.checks.impl.combat.*;
import ac.grim.grimac.checks.impl.packetorder.PostActionSlot;
import ac.grim.grimac.checks.impl.packetorder.PostMovementAttack;
import ac.grim.grimac.checks.impl.packetorder.PostMovementSlot;
import ac.grim.grimac.checks.impl.packetorder.PostMovementUse;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.*;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.*;

class PunishmentGroupTest {
    private static final Map<Class<?>, Set<String>> EXPECTED = Map.ofEntries(
            Map.entry(PostActionSlot.class, Set.of("Post")),
            Map.entry(PostMovementSlot.class, Set.of("Post")),
            Map.entry(PostMovementAttack.class, Set.of("Post")),
            Map.entry(PostMovementUse.class, Set.of("Post")),
            Map.entry(IllegalFastSwapBack.class, Set.of("ModernCombat")),
            Map.entry(TriggerBot.class, Set.of("ModernCombat")),
            Map.entry(AutoClicker.class, Set.of("Autoclicker")),
            Map.entry(AimAssist.class, Set.of("ModernCombat")),
            Map.entry(AngleRetentionFailure.class, Set.of("ModernCombat")),
            Map.entry(AutoShieldBreaker.class, Set.of("ModernCombat")),
            Map.entry(StunSlam.class, Set.of("ModernCombat")),
            Map.entry(CombatML.class, Set.of("ModernCombat")),
            Map.entry(AutoJumpReset.class, Set.of("ModernCombat")));

    @ParameterizedTest
    @ValueSource(strings = {"de", "en", "es", "fr", "it", "ja", "nl", "pt", "ru", "tr", "zh"})
    void everyNewCheckResolvesToItsGroup(String language) throws Exception {
        Map<String, Map<String, Map<String, Object>>> root;
        try (InputStream stream = PunishmentManager.class.getResourceAsStream("/punishments/" + language + ".yml")) {
            root = new Yaml().load(stream);
        }
        for (Map.Entry<Class<?>, Set<String>> expected : EXPECTED.entrySet()) {
            CheckData data = expected.getKey().getAnnotation(CheckData.class);
            AbstractCheck check = mock(AbstractCheck.class);
            when(check.getCheckName()).thenReturn(data.name());
            when(check.getAlternativeName()).thenReturn(data.alternativeName());
            Set<String> groups = new HashSet<>();
            for (Map.Entry<String, Map<String, Object>> group : root.get("Punishments").entrySet()) {
                @SuppressWarnings("unchecked")
                List<String> patterns = (List<String>) group.getValue().get("checks");
                if (!PunishmentManager.resolveChecks(patterns, List.of(check), new HashSet<>()).isEmpty()) {
                    groups.add(group.getKey());
                }
            }
            assertEquals(expected.getValue(), groups, data.name());
        }
    }
}
