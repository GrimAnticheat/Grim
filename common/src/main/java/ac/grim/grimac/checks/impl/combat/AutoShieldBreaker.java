package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.SampleWindow;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "AutoShieldBreaker", stableKey = "grim.combat.auto_shield_breaker", description = "Repeatedly swapped to an axe as soon as a player raised a shield", experimental = true)
public class AutoShieldBreaker extends CombatCheck {
    private static final Verbose V = Verbose.of("fast={uint}, samples={uint}, variance={f64}");
    private static final int MIN_LOWERED_TICKS = 10;
    private static final int MAX_COMBO_TICKS = 20;
    private static final int NOT_FAST = MAX_COMBO_TICKS;

    private SampleWindow reactions;
    private SampleWindow hitDelays;
    private int minFast;
    private int maxReaction;
    private double maxVariance;
    private int loweredTicks;
    private int ticksSinceRaise = -1;
    private int swapTick = -1;
    private int hitTick = -1;

    public AutoShieldBreaker(GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_9);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        CombatTick tick = history.get(0);
        if (!tick.reliable || !tick.hasTarget) {
            onReset();
            return;
        }

        if (ticksSinceRaise >= 0) {
            ticksSinceRaise++;
        } else if (tick.targetBlocking && loweredTicks >= MIN_LOWERED_TICKS) {
            ticksSinceRaise = 0;
        }
        loweredTicks = tick.targetBlocking ? 0 : loweredTicks + 1;
        if (ticksSinceRaise < 0) return;

        if (hitTick < 0) {
            if (tick.swapped && swapTick < 0) swapTick = ticksSinceRaise;
            if (tick.axeHitOnShield) hitTick = ticksSinceRaise;
        } else if (tick.swapped) {
            addSample(swapTick < 0 ? NOT_FAST : swapTick, swapTick < 0 ? NOT_FAST : hitTick - swapTick);
        }
        if (ticksSinceRaise >= MAX_COMBO_TICKS) {
            if (hitTick >= 0) {
                addSample(NOT_FAST, NOT_FAST);
            } else {
                clearCombo();
            }
        }
    }

    private void addSample(int reaction, int hitDelay) {
        clearCombo();
        reactions.add(reaction);
        hitDelays.add(hitDelay);
        if (!reactions.isFull()) return;

        int fast = 0;
        for (int ticks = 0; ticks <= maxReaction; ticks++) {
            fast += reactions.count(ticks);
        }
        double variance = hitDelays.variance();
        if (fast >= minFast && variance <= maxVariance) {
            flag(V.write(verbose()).uint(fast).uint(reactions.size()).f64(variance));
            reactions.clear();
            hitDelays.clear();
        } else {
            reward();
        }
    }

    private void clearCombo() {
        ticksSinceRaise = -1;
        swapTick = -1;
        hitTick = -1;
    }

    @Override
    protected void onReset() {
        clearCombo();
        loweredTicks = 0;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        int samples = Math.max(5, config.getIntElse(getConfigName() + ".min-samples", 10));
        reactions = new SampleWindow(samples);
        hitDelays = new SampleWindow(samples);
        minFast = Math.min(samples, Math.max(3, config.getIntElse(getConfigName() + ".min-fast", 8)));
        maxReaction = config.getIntElse(getConfigName() + ".max-reaction-ticks", 1);
        maxVariance = config.getDoubleElse(getConfigName() + ".max-variance", 0.5);
    }
}
