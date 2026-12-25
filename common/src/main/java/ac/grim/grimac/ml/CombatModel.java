package ac.grim.grimac.ml;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;

public final class CombatModel {
    static final String HEADER = "GRIM-COMBAT-MODEL 1 ";
    private static final long MAX_FILE_BYTES = 32L * 1024 * 1024;

    public record Score(double probability, @NotNull String reasons) {}

    private static final class Content {
        private int schema;
        private int windowTicks;
        private String[] features;
        private double bias;
        private double threshold;
        private Tree[] trees;
    }

    private static final class Tree {
        private int[] feature;
        private double[] threshold;
        private int[] left;
        private int[] right;
        private double[] value;
    }

    private final Content content;
    private final String version;

    private CombatModel(Content content, String version) {
        this.content = content;
        this.version = version;
    }

    public static @NotNull CombatModel load(@NotNull Path file) throws IOException {
        if (Files.size(file) > MAX_FILE_BYTES) throw new IOException("the model is too large");
        return parse(Files.readString(file, StandardCharsets.UTF_8));
    }

    static @NotNull CombatModel parse(@NotNull String text) throws IOException {
        int lineEnd = text.indexOf('\n');
        if (lineEnd < 0 || !text.startsWith(HEADER)) throw new IOException("it is not a combat model");
        String checksum = text.substring(HEADER.length(), lineEnd).trim();
        String body = text.substring(lineEnd + 1);
        if (!checksum.equals(sha256(body))) throw new IOException("the checksum does not match");

        Content content;
        try {
            content = new Gson().fromJson(body, Content.class);
        } catch (JsonParseException e) {
            throw new IOException("the content is not valid", e);
        }
        validate(content);
        return new CombatModel(content, checksum.substring(0, 8));
    }

    static @NotNull String sha256(@NotNull String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void validate(Content content) throws IOException {
        if (content == null || content.schema != CombatSchema.VERSION || content.windowTicks != CombatSchema.WINDOW_TICKS) {
            throw new IOException("it was trained for another feature schema");
        }
        if (content.features == null || !List.of(content.features).equals(CombatFeatures.NAMES)) {
            throw new IOException("its features do not match");
        }
        if (!Double.isFinite(content.bias) || !(content.threshold > 0 && content.threshold < 1) || content.trees == null || content.trees.length == 0) {
            throw new IOException("the content is not valid");
        }
        for (Tree tree : content.trees) {
            if (!isValid(tree)) throw new IOException("it contains an invalid tree");
        }
    }

    private static boolean isValid(Tree tree) {
        if (tree == null || tree.feature == null || tree.threshold == null || tree.left == null || tree.right == null || tree.value == null) return false;
        int nodes = tree.feature.length;
        if (nodes == 0 || tree.threshold.length != nodes || tree.left.length != nodes || tree.right.length != nodes || tree.value.length != nodes) return false;
        for (int node = 0; node < nodes; node++) {
            if (!Double.isFinite(tree.value[node])) return false;
            if (tree.feature[node] < 0) continue;
            if (tree.feature[node] >= CombatFeatures.NAMES.size() || !Double.isFinite(tree.threshold[node])) return false;
            if (tree.left[node] <= node || tree.left[node] >= nodes || tree.right[node] <= node || tree.right[node] >= nodes) return false;
        }
        return true;
    }

    public double threshold() {
        return content.threshold;
    }

    public @NotNull String version() {
        return version;
    }

    public @NotNull Score score(double @NotNull [] features) {
        double[] contributions = new double[features.length];
        double sum = content.bias;
        for (Tree tree : content.trees) {
            int node = 0;
            while (tree.feature[node] >= 0) {
                int feature = tree.feature[node];
                int next = (float) features[feature] <= tree.threshold[node] ? tree.left[node] : tree.right[node];
                contributions[feature] += tree.value[next] - tree.value[node];
                node = next;
            }
            sum += tree.value[node];
        }
        return new Score(1 / (1 + Math.exp(-sum)), topReasons(contributions));
    }

    private static String topReasons(double[] contributions) {
        Integer[] order = new Integer[contributions.length];
        Arrays.setAll(order, i -> i);
        Arrays.sort(order, (a, b) -> Double.compare(contributions[b], contributions[a]));
        StringBuilder reasons = new StringBuilder();
        for (int i = 0; i < 3 && contributions[order[i]] > 0; i++) {
            if (i > 0) reasons.append(' ');
            reasons.append(CombatFeatures.NAMES.get(order[i]));
        }
        return reasons.toString();
    }
}
