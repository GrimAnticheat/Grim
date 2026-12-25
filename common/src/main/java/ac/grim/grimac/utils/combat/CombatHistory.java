package ac.grim.grimac.utils.combat;

import org.jetbrains.annotations.NotNull;

public final class CombatHistory {
    public static final int CAPACITY = 128;

    private final CombatTick[] ticks = new CombatTick[CAPACITY];
    private long nextIndex;
    private int size;

    public CombatHistory() {
        for (int i = 0; i < CAPACITY; i++) {
            ticks[i] = new CombatTick();
        }
        ticks[0].clear(0);
    }

    public @NotNull CombatTick current() {
        return ticks[(int) (nextIndex % CAPACITY)];
    }

    public void complete() {
        nextIndex++;
        size = Math.min(size + 1, CAPACITY - 1);
        current().clear(nextIndex);
    }

    public int size() {
        return size;
    }

    public @NotNull CombatTick get(int ago) {
        if (ago < 0 || ago >= size) throw new IndexOutOfBoundsException(ago);
        return ticks[(int) ((nextIndex - 1 - ago) % CAPACITY)];
    }

    public boolean isReliable(int count) {
        if (count > size) return false;
        for (int ago = 0; ago < count; ago++) {
            if (!get(ago).reliable) return false;
        }
        return true;
    }

    public void reset() {
        nextIndex++;
        size = 0;
        current().clear(nextIndex);
    }
}
