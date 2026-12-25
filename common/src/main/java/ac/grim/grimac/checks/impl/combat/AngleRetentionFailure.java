package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.api.config.ConfigManager;
import ac.grim.grimac.api.storage.verbose.Verbose;
import ac.grim.grimac.checks.CheckData;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import ac.grim.grimac.utils.combat.RayState;
import ac.grim.grimac.utils.combat.SampleWindow;
import ac.grim.grimac.utils.math.GrimMath;
import org.jetbrains.annotations.NotNull;

@CheckData(name = "AngleRetentionFailure", stableKey = "grim.combat.angle_retention", description = "Repeatedly snapped to a player to attack and then back", experimental = true)
public class AngleRetentionFailure extends CombatCheck {
    private static final Verbose V = Verbose.of("snaps={uint}, attacks={uint}, angle={f64}, return={f64}");
    private static final int RETURN_TICKS = 2;
    private static final int REQUIRED_TICKS = RETURN_TICKS + 3;

    private SampleWindow snaps;
    private int minSnaps;
    private double minSnapAngle;
    private double maxReturnAngle;

    public AngleRetentionFailure(GrimPlayer player) {
        super(player);
    }

    @Override
    protected void onTick(@NotNull CombatHistory history) {
        if (!history.isReliable(REQUIRED_TICKS)) return;
        CombatTick attack = history.get(RETURN_TICKS);
        if (attack.targetAttacks == 0) return;

        CombatTick before = history.get(RETURN_TICKS + 2);
        double snapAngle = angle(before, attack);
        double returnAngle = Math.min(angle(before, history.get(0)), angle(before, history.get(1)));
        boolean snapped = before.ray == RayState.OUTSIDE && snapAngle >= minSnapAngle && returnAngle <= maxReturnAngle;
        snaps.add(snapped ? 1 : 0);

        if (!snapped) {
            reward();
        } else if (snaps.count(1) >= minSnaps) {
            flag(V.write(verbose()).uint(snaps.count(1)).uint(snaps.size()).f64(snapAngle).f64(returnAngle));
            snaps.clear();
        }
    }

    private static double angle(CombatTick first, CombatTick second) {
        double firstPitch = Math.toRadians(first.pitch);
        double secondPitch = Math.toRadians(second.pitch);
        double yaw = Math.toRadians(GrimMath.wrapDegrees(second.yaw - first.yaw));
        double cosine = Math.sin(firstPitch) * Math.sin(secondPitch) + Math.cos(firstPitch) * Math.cos(secondPitch) * Math.cos(yaw);
        return Math.toDegrees(Math.acos(Math.max(-1, Math.min(1, cosine))));
    }

    @Override
    public void onReload(@NotNull ConfigManager config) {
        int attacks = Math.max(5, config.getIntElse(getConfigName() + ".sample-size", 20));
        snaps = new SampleWindow(attacks);
        minSnaps = Math.min(attacks, Math.max(3, config.getIntElse(getConfigName() + ".min-snaps", 8)));
        minSnapAngle = config.getDoubleElse(getConfigName() + ".min-snap-angle", 20.0);
        maxReturnAngle = config.getDoubleElse(getConfigName() + ".max-return-angle", 3.0);
    }
}
