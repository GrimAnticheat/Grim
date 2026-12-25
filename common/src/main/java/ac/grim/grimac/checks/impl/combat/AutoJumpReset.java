package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.SampleWindow;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "AutoJumpReset", stableKey = "grim.combat.auto_jump_reset", description = "Jumped on the same tick after almost every knockback", experimental = true)
public class AutoJumpReset extends CombatCheck {
    private static final Verbose V = Verbose.of("jumps={uint}, knockbacks={uint}, delay={uint}");
    private static final int MAX_OFFSET = 1;
    private static final int REQUIRED_TICKS = 5;
    private static final int NO_RESET = -1;

    private SampleWindow offsets;
    private double minRate;

    public AutoJumpReset(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        if (!history.isReliable(REQUIRED_TICKS)) return;
        if (!history.get(MAX_OFFSET).knockback || !history.get(MAX_OFFSET + 1).onGround) return;
        for (int ago = MAX_OFFSET + 1; ago < REQUIRED_TICKS; ago++) {
            if (history.get(ago).jump || history.get(ago).knockback) return;
        }

        int offset = history.get(1).jump ? 0 : history.get(0).jump ? 1 : NO_RESET;
        offsets.add(offset);
        if (!offsets.isFull()) return;

        int best = offsets.count(0) >= offsets.count(1) ? 0 : 1;
        int jumps = offsets.count(best);
        if (jumps >= minRate * offsets.size()) {
            flag(V.write(verbose()).uint(jumps).uint(offsets.size()).uint(best));
        } else {
            reward();
        }
        offsets.clear();
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        offsets = new SampleWindow(Math.max(10, config.getIntElse(getConfigName() + ".min-samples", 30)));
        minRate = config.getDoubleElse(getConfigName() + ".min-rate", 0.95);
    }
}
