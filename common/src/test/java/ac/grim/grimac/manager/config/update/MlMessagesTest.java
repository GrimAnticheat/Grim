package ac.grim.grimac.manager.config.update;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.yaml.snakeyaml.Yaml;

import java.io.InputStream;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.junit.jupiter.api.Assertions.*;

class MlMessagesTest {
    @ParameterizedTest
    @ValueSource(strings = {"de", "en", "es", "fr", "it", "ja", "nl", "pt", "ru", "tr", "zh"})
    void everyLanguageHasTheSameMlMessages(String language) throws Exception {
        Map<String, Object> messages = load(language);
        assertEquals(GrimConfigSpecs.messages().latestVersion, messages.get("config-version"));
        assertEquals(mlMessages(load("en")), mlMessages(messages));
        assertEquals(11, mlMessages(messages).size());
        assertEquals(4, ((List<?>) messages.get("help")).stream().filter(line -> line.toString().startsWith("/grim ml ")).count());
    }

    private static Map<String, Object> mlMessages(Map<String, Object> messages) {
        Map<String, Object> ml = new TreeMap<>(messages);
        ml.keySet().removeIf(key -> !key.startsWith("ml-"));
        return ml;
    }

    private static Map<String, Object> load(String language) throws Exception {
        try (InputStream stream = MlMessagesTest.class.getResourceAsStream("/messages/" + language + ".yml")) {
            return new Yaml().load(stream);
        }
    }
}
