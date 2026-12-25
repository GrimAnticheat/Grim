package ac.grim.grimac.checks.impl.combat;

import ac.grim.grimac.testing.CheckHarness;
import ac.grim.grimac.utils.combat.CombatHistory;
import ac.grim.grimac.utils.combat.CombatTick;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;

import java.util.Random;
import java.util.function.Consumer;

final class CombatScenario<T extends CombatCheck> implements AutoCloseable {
    final CheckHarness harness;
    final T check;
    final CombatHistory history = new CombatHistory();
    final Random random;

    CombatScenario(Class<T> type, long seed) throws ReflectiveOperationException {
        harness = new CheckHarness(ClientVersion.V_1_21_4, ServerVersion.V_1_21_4);
        check = harness.addStubOnly(type);
        random = new Random(seed);
    }

    void tick(Consumer<CombatTick> setup) {
        CombatTick tick = history.current();
        tick.reliable = true;
        tick.hasTarget = true;
        tick.onGround = true;
        tick.charge = 1;
        setup.accept(tick);
        history.complete();
        check.onTick(history);
    }

    void idle(int ticks) {
        for (int i = 0; i < ticks; i++) tick(tick -> {});
    }

    int flags() {
        return harness.flags(check);
    }

    int gaussian(double mean, double deviation, int min) {
        return (int) Math.max(min, Math.round(mean + random.nextGaussian() * deviation));
    }

    @Override
    public void close() {
        harness.close();
    }
}
