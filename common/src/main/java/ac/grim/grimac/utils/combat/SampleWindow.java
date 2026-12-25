package ac.grim.grimac.utils.combat;

import java.util.Arrays;

public final class SampleWindow {
    private final double[] values;
    private int size;
    private int next;

    public SampleWindow(int capacity) {
        values = new double[Math.max(1, capacity)];
    }

    public void add(double value) {
        values[next] = value;
        next = (next + 1) % values.length;
        size = Math.min(size + 1, values.length);
    }

    public boolean isFull() {
        return size == values.length;
    }

    public int size() {
        return size;
    }

    public void clear() {
        size = 0;
        next = 0;
    }

    public int count(double value) {
        int count = 0;
        for (int i = 0; i < size; i++) {
            if (values[i] == value) count++;
        }
        return count;
    }

    public double mean() {
        double sum = 0;
        for (int i = 0; i < size; i++) sum += values[i];
        return size == 0 ? 0 : sum / size;
    }

    public double variance() {
        double mean = mean();
        double sum = 0;
        for (int i = 0; i < size; i++) sum += (values[i] - mean) * (values[i] - mean);
        return size == 0 ? 0 : sum / size;
    }

    public double median() {
        if (size == 0) return 0;
        double[] sorted = Arrays.copyOf(values, size);
        Arrays.sort(sorted);
        return size % 2 == 1 ? sorted[size / 2] : (sorted[size / 2 - 1] + sorted[size / 2]) / 2;
    }
}
