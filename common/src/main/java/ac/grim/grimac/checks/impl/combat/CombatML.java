package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.GrimAPI;
import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.ml.CombatModel;
import ac.grim.grimac.ml.CombatSchema;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.SampleWindow;
import org.jetbrains.annotations.NotNull;

import java.nio.ByteBuffer;

@CheckData(name = "CombatML", stableKey = "grim.combat.ml", description = "Fought like the cheaters in the training data", experimental = true)
public class CombatML extends CombatCheck {
    private static final Verbose V = Verbose.of("probability={f64}, windows={uint}/{uint}, reasons={str}");

    private SampleWindow suspicious;
    private int minSuspicious;
    private ByteBuffer window;
    private long firstIndex;
    private String modelVersion;

    public CombatML(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        CombatModel model = GrimAPI.INSTANCE.getMlManager().getModel();
        if (model == null) {
            window = null;
            return;
        }
        CombatTick tick = history.get(0);
        if (!tick.hasTarget) return;

        if (window == null) {
            window = ByteBuffer.allocate(CombatSchema.WINDOW_TICKS * CombatSchema.TICK_BYTES);
            firstIndex = tick.index;
        }
        CombatSchema.write(window, tick, firstIndex);
        if (!window.hasRemaining()) {
            byte[] ticks = window.array();
            window = null;
            GrimAPI.INSTANCE.getMlManager().score(model, ticks, score -> player.runSafely(() -> onScore(model, score)));
        }
    }

    void onScore(CombatModel model, CombatModel.Score score) {
        if (!isEnabled()) return;
        if (!model.version().equals(modelVersion)) {
            modelVersion = model.version();
            suspicious.clear();
        }

        boolean above = score.probability() >= model.threshold();
        suspicious.add(above ? 1 : 0);
        if (!above) {
            reward();
        } else if (suspicious.count(1) >= minSuspicious) {
            flag(V.write(verbose()).f64(score.probability()).uint(suspicious.count(1)).uint(suspicious.size()).str(score.reasons()));
            suspicious.clear();
        }
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        int windows = Math.max(3, config.getIntElse(getConfigName() + ".window-history", 8));
        suspicious = new SampleWindow(windows);
        minSuspicious = Math.min(windows, Math.max(3, config.getIntElse(getConfigName() + ".min-suspicious-windows", 5)));
    }
}
