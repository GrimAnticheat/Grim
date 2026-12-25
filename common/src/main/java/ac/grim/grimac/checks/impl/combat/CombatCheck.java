package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.checks.Check;
import ac.grim.grimac.checks.type.PacketReceiveListener;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTracker;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import org.jetbrains.annotations.NotNull;

public abstract class CombatCheck extends Check implements PacketReceiveListener {
    private long lastCompleted;
    private long lastReset;

    protected CombatCheck(GrimPlayer player) {
        super(player);
    }

    @Override
    public final void onPacketReceive(PacketReceiveEvent event) {
        CombatTracker tracker = player.checkManager.get(CombatTracker.class);
        if (tracker.getResets() != lastReset) {
            lastReset = tracker.getResets();
            onReset();
        }
        if (tracker.getCompletedTicks() != lastCompleted) {
            lastCompleted = tracker.getCompletedTicks();
            if (isEnabled() && tracker.getHistory().size() > 0) {
                onTick(tracker.getHistory());
            }
        }
    }

    protected abstract void onTick(@NotNull CombatHistory history);

    protected void onReset() {
    }
}
