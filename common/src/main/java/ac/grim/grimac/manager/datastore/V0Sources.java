package ac.grim.grimac.manager.datastore;

import ac.grim.grimac.api.config.ConfigManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/** Legacy source selection is independent of the current destination routes. */
public final class V0Sources {

    private V0Sources() {}

    public record V0Source(String type, String jdbcUrl, @Nullable String username,
                           @Nullable String password, String summary) {}

    /**
     * Returns {@code null} when no usable legacy source is found — either the
     * on-disk SQLite file is absent (fresh install, or migration already run)
     * or {@code history.database.type} is set to {@code noop}.
     */
    public static @Nullable V0Source detect(@NotNull Path dataFolder, @NotNull ConfigManager cfg) {
        String source = cfg.getStringElse("database.migration.source", "auto").trim();
        boolean inline = source.equalsIgnoreCase("auto");
        if (inline) source = cfg.getStringElse("history.database.type", "sqlite").trim();
        return switch (source.toLowerCase(Locale.ROOT)) {
            case "sqlite" -> sqliteSource(dataFolder);
            case "mysql" -> networkSource(cfg, inline, "mysql");
            case "postgresql", "postgres" -> networkSource(cfg, inline, "postgres");
            default -> null;
        };
    }

    public static @Nullable V0Source sqliteSource(@NotNull Path dataFolder) {
        Path legacy = dataFolder.resolve("violations.sqlite");
        if (!Files.isRegularFile(legacy)) {
            // Older builds dropped the file at <dataFolder>/data/violations.sqlite.
            // Fall back to that layout before giving up.
            Path fallback = dataFolder.resolve("data").resolve("violations.sqlite");
            if (!Files.isRegularFile(fallback)) return null;
            legacy = fallback;
        }
        return new V0Source(
                "sqlite",
                "jdbc:sqlite:" + legacy.toAbsolutePath(),
                null, null,
                "sqlite file " + legacy.getFileName());
    }

    private static V0Source networkSource(ConfigManager cfg, boolean inline, String backend) {
        boolean mysql = backend.equals("mysql");
        String protocol = mysql ? "mysql" : "postgresql";
        String prefix = inline ? "history.database." : backend + ".";
        String host = cfg.getStringElse(prefix + "host", "localhost");
        int port = cfg.getIntElse(prefix + "port", mysql ? 3306 : 5432);
        String database = cfg.getStringElse(prefix + "database", "grimac");
        String username = cfg.getStringElse(prefix + (inline ? "username" : "user"), mysql ? "root" : "postgres");
        String password = cfg.getStringElse(prefix + "password", "");
        String url = "jdbc:" + protocol + "://" + host + ":" + port + "/" + database;
        return new V0Source(protocol, url, username, password, protocol + " " + host + ":" + port + "/" + database);
    }
}
