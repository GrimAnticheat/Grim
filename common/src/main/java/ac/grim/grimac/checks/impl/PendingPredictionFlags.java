package ac.grim.grimac.checks.impl;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Flag records awaiting a prediction on the player's packet thread. */
public final class PendingPredictionFlags<T> {
    private final Consumer<T> emit;
    private List<T> pending = new ArrayList<>();
    private List<T> processing = new ArrayList<>();

    public PendingPredictionFlags(Consumer<T> emit) {
        this.emit = emit;
    }

    public void add(T flag) {
        pending.add(flag);
    }

    public void drain(boolean reliable) {
        if (pending.isEmpty() || !processing.isEmpty()) return;
        if (!reliable) {
            pending.clear();
            return;
        }

        // Callbacks can queue new flags or reenter prediction. Only this tick's batch is eligible.
        List<T> batch = pending;
        pending = processing;
        processing = batch;
        try {
            batch.forEach(emit);
        } finally {
            // An interrupted prediction's records must not be retried on a later tick.
            batch.clear();
        }
    }
}
