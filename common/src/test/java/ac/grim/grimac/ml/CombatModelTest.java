package ac.grim.grimac.ml;

import ac.grim.grimac.testing.LoggerStub;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CombatModelTest {
    private static byte[] resource(String name) throws IOException {
        try (InputStream stream = CombatModelTest.class.getResourceAsStream("/ml/" + name)) {
            return stream.readAllBytes();
        }
    }

    private static String model() throws IOException {
        return new String(resource("synthetic-model.grimml"), StandardCharsets.UTF_8);
    }

    private static String withBody(String body) {
        return CombatModel.HEADER + CombatModel.sha256(body) + "\n" + body;
    }

    private static String body() throws IOException {
        return model().substring(model().indexOf('\n') + 1);
    }

    @Test
    void featuresAndScoresMatchPython() throws IOException {
        CombatModel model = CombatModel.parse(model());
        byte[] windows = resource("windows.bin");
        List<String> expected = new String(resource("expected.csv"), StandardCharsets.UTF_8).lines().toList();
        int size = CombatSchema.WINDOW_TICKS * CombatSchema.TICK_BYTES;
        assertEquals(windows.length / size, expected.size());

        for (int i = 0; i < expected.size(); i++) {
            double[] values = Arrays.stream(expected.get(i).split(",")).mapToDouble(Double::parseDouble).toArray();
            double[] features = CombatFeatures.extract(Arrays.copyOfRange(windows, i * size, (i + 1) * size));
            assertEquals(CombatFeatures.NAMES.size(), features.length);
            for (int feature = 0; feature < features.length; feature++) {
                assertEquals(values[feature + 1], features[feature], 1e-12, CombatFeatures.NAMES.get(feature) + " in window " + i);
            }
            assertEquals(values[0], model.score(features).probability(), 1e-12, "window " + i);
        }
    }

    @Test
    void explainsTheScore() throws IOException {
        CombatModel model = CombatModel.parse(model());
        byte[] window = Arrays.copyOfRange(resource("windows.bin"), CombatSchema.WINDOW_TICKS * CombatSchema.TICK_BYTES,
                2 * CombatSchema.WINDOW_TICKS * CombatSchema.TICK_BYTES);
        String[] reasons = model.score(CombatFeatures.extract(window)).reasons().split(" ");
        assertTrue(reasons.length <= 3);
        assertTrue(CombatFeatures.NAMES.containsAll(List.of(reasons)));
    }

    @Test
    void refusesDamagedOrForeignModels() throws IOException {
        String body = body();
        assertDoesNotThrow(() -> CombatModel.parse(withBody(body)));
        assertThrows(IOException.class, () -> CombatModel.parse(model().replaceFirst("0\\.9", "0.1")));
        assertThrows(IOException.class, () -> CombatModel.parse("hello"));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody("not json")));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody("{}")));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody(body.replace("\"schema\":1", "\"schema\":2"))));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody(body.replace("click_rate", "other"))));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody(body.replaceFirst("\"left\":\\[1", "\"left\":[0"))));
        assertThrows(IOException.class, () -> CombatModel.parse(withBody(body.replaceFirst("\"left\":\\[1", "\"left\":[9999"))));
    }

    @Test
    void managerKeepsRunningWithoutAUsableModel(@TempDir Path directory) throws Exception {
        try (LoggerStub ignored = new LoggerStub()) {
            MlManager manager = new MlManager();
            Path file = directory.resolve(MlManager.MODEL_FILE);
            manager.loadModel(file);
            assertNull(manager.getModel());
            Files.writeString(file, model());
            manager.loadModel(file);
            assertNotNull(manager.getModel());
            Files.writeString(file, "damaged");
            manager.loadModel(file);
            assertNull(manager.getModel());
        }
    }
}
