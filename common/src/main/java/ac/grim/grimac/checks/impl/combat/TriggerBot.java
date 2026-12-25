package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.RayState;
import ac.grim.grimac.utils.combat.SampleWindow;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "TriggerBot", stableKey = "grim.combat.trigger_bot", description = "Repeatedly attacked as soon as the crosshair reached a player", experimental = true)
public class TriggerBot extends CombatCheck {
    private static final Verbose V = Verbose.of("samples={uint}, delay={f64}, variance={f64}, early={uint}");
    private static final int MAX_DELAY = 10;
    private static final int EARLY_TICKS = 5;

    private SampleWindow delays;
    private SampleWindow earlyClicks;
    private double maxMeanDelay;
    private double maxVariance;
    private double maxEarlyRate;
    private int ticksSinceEntry = -1;
    private boolean early;

    public TriggerBot(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        CombatTick tick = history.get(0);
        if (!tick.reliable) {
            ticksSinceEntry = -1;
            return;
        }

        if (ticksSinceEntry >= 0) {
            ticksSinceEntry++;
        } else if (isEntry(history)) {
            ticksSinceEntry = 0;
            early = false;
            for (int ago = 1; ago <= EARLY_TICKS; ago++) {
                early |= history.get(ago).clicks > 0;
            }
        }
        if (ticksSinceEntry < 0) return;

        if (tick.targetAttacks > 0) {
            addSample(ticksSinceEntry);
        } else if (ticksSinceEntry >= MAX_DELAY || tick.ray == RayState.OUTSIDE) {
            addSample(MAX_DELAY);
        }
    }

    private boolean isEntry(CombatHistory history) {
        if (!history.isReliable(EARLY_TICKS + 1)) return false;
        return history.get(0).ray == RayState.INSIDE && history.get(1).ray == RayState.OUTSIDE && history.get(1).charge >= 1;
    }

    private void addSample(int delay) {
        ticksSinceEntry = -1;
        delays.add(delay);
        earlyClicks.add(early ? 1 : 0);
        if (!delays.isFull()) return;

        double mean = delays.mean();
        double variance = delays.variance();
        if (mean <= maxMeanDelay && variance <= maxVariance && earlyClicks.mean() <= maxEarlyRate) {
            flag(V.write(verbose()).uint(delays.size()).f64(mean).f64(variance).uint(earlyClicks.count(1)));
            delays.clear();
            earlyClicks.clear();
        } else {
            reward();
        }
    }

    @Override
    protected void onReset() {
        ticksSinceEntry = -1;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        int samples = Math.max(10, config.getIntElse(getConfigName() + ".min-samples", 20));
        delays = new SampleWindow(samples);
        earlyClicks = new SampleWindow(samples);
        maxMeanDelay = config.getDoubleElse(getConfigName() + ".max-mean-delay-ticks", 1.0);
        maxVariance = config.getDoubleElse(getConfigName() + ".max-variance", 0.5);
        maxEarlyRate = config.getDoubleElse(getConfigName() + ".max-early-rate", 0.05);
    }
}
