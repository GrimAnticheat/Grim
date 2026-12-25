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

@CheckData(name = "StunSlam", stableKey = "grim.combat.stun_slam", description = "Repeatedly followed a shield break with a mace smash at machine speed", experimental = true)
public class StunSlam extends CombatCheck {
    private static final Verbose V = Verbose.of("combos={uint}, delay={f64}, deviation={f64}");
    private static final int MAX_COMBO_TICKS = 10;

    private SampleWindow delays;
    private double maxMeanDelay;
    private double maxDeviation;
    private int ticksSinceBreak = -1;

    public StunSlam(GrimPlayer player) {
        super(player);
    }

    @Override
    public boolean isApplicable() {
        return player.getClientVersion().isNewerThanOrEquals(ClientVersion.V_1_21);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        CombatTick tick = history.get(0);
        if (!tick.reliable) {
            onReset();
            return;
        }

        if (tick.axeHitOnShield) {
            ticksSinceBreak = 0;
        } else if (ticksSinceBreak >= 0 && ++ticksSinceBreak > MAX_COMBO_TICKS) {
            ticksSinceBreak = -1;
        }
        if (ticksSinceBreak < 0 || !tick.maceSmash) return;

        delays.add(ticksSinceBreak);
        ticksSinceBreak = -1;
        if (!delays.isFull()) return;

        double mean = delays.mean();
        double deviation = Math.sqrt(delays.variance());
        if (mean <= maxMeanDelay && deviation <= maxDeviation) {
            flag(V.write(verbose()).uint(delays.size()).f64(mean).f64(deviation));
            delays.clear();
        } else {
            reward();
        }
    }

    @Override
    protected void onReset() {
        ticksSinceBreak = -1;
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        delays = new SampleWindow(Math.max(5, config.getIntElse(getConfigName() + ".min-samples", 10)));
        maxMeanDelay = config.getDoubleElse(getConfigName() + ".max-mean-delay-ticks", 1.0);
        maxDeviation = config.getDoubleElse(getConfigName() + ".max-deviation-ticks", 0.3);
    }
}
