package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "AutoClicker", stableKey = "grim.combat.auto_clicker", description = "Clicked with machine-like timing", experimental = true)
public class AutoClicker extends CombatCheck {
    private static final Verbose V = Verbose.of("cps={f64}, deviation={f64}, clicks={uint}");
    private static final int MAX_INTERVAL = 4;
    private static final double TICK_ALIGNED_MARGIN = 0.05;

    private double[] clickTicks;
    private int clicks;
    private int suspiciousWindows;
    private double maxDeviation;
    private double maxAlignedDeviation;

    public AutoClicker(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        CombatTick tick = history.get(0);
        if (!tick.reliable || tick.clickNoise || clicks > 0 && tick.index - clickTicks[clicks - 1] > MAX_INTERVAL) {
            onReset();
        }
        if (!tick.reliable || tick.clickNoise) return;

        for (int i = 0; i < tick.clicks; i++) {
            clickTicks[clicks++] = tick.index;
            if (clicks == clickTicks.length) {
                evaluate();
                clicks = 0;
            }
        }
    }

    private void evaluate() {
        double center = (clicks - 1) / 2.0;
        double meanTick = 0;
        for (double clickTick : clickTicks) meanTick += clickTick;
        meanTick /= clicks;

        double covariance = 0;
        double spread = 0;
        for (int i = 0; i < clicks; i++) {
            covariance += (i - center) * (clickTicks[i] - meanTick);
            spread += (i - center) * (i - center);
        }
        double interval = covariance / spread;

        double squared = 0;
        for (int i = 0; i < clicks; i++) {
            double residual = clickTicks[i] - meanTick - interval * (i - center);
            squared += residual * residual;
        }
        double deviation = Math.sqrt(squared / clicks);

        boolean aligned = Math.abs(interval - Math.rint(interval)) < TICK_ALIGNED_MARGIN;
        if (interval <= 0 || deviation > (aligned ? maxAlignedDeviation : maxDeviation)) {
            suspiciousWindows = 0;
            reward();
        } else if (++suspiciousWindows >= 2) {
            suspiciousWindows = 0;
            flag(V.write(verbose()).f64(20 / interval).f64(deviation).uint(clicks * 2));
        }
    }

    @Override
    protected void onReset() {
        clicks = 0;
        suspiciousWindows = 0;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        clickTicks = new double[Math.max(60, config.getIntElse(getConfigName() + ".min-samples", 200) / 2)];
        maxDeviation = config.getDoubleElse(getConfigName() + ".max-deviation-ticks", 0.3);
        maxAlignedDeviation = config.getDoubleElse(getConfigName() + ".max-aligned-deviation-ticks", 0.1);
        clicks = 0;
    }
}
