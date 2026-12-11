package pro.gravit.launcher.gui.core.config;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.Properties;

/** Local download-directory preference. Never moves or deletes existing game files. */
public final class DownloadDirectory {
    private DownloadDirectory() {}

    public static Path defaultPath() {
        if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).startsWith("windows")) {
            return Path.of("C:\\AVRORA");
        }
        return Path.of(System.getProperty("user.home"), "AVRORA").toAbsolutePath();
    }

    private static Path configPath() {
        return Path.of(System.getProperty("user.home"), ".avrora", "launcher.properties");
    }

    public static Path load() {
        Path config = configPath();
        try (var in = Files.newBufferedReader(config)) {
            Properties properties = new Properties();
            properties.load(in);
            String value = properties.getProperty("downloadDirectory", "");
            if (!value.isBlank()) {
                Path path = Path.of(value).normalize();
                if (path.isAbsolute() && path.getParent() != null) return path;
            }
        } catch (IOException | RuntimeException ignored) {
            // Missing or invalid local settings: keep the default.
        }
        return defaultPath();
    }

    public static void save(Path path) throws IOException {
        Path config = configPath();
        Files.createDirectories(config.getParent());
        Properties properties = new Properties();
        if (Files.isRegularFile(config)) {
            try (var in = Files.newBufferedReader(config)) { properties.load(in); }
        }
        properties.setProperty("downloadDirectory", path.toAbsolutePath().normalize().toString());
        Path temporary = Files.createTempFile(config.getParent(), "launcher-", ".tmp");
        try {
            try (var out = Files.newBufferedWriter(temporary)) {
                properties.store(out, "AVRORA launcher preferences");
            }
            Files.move(temporary, config, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }
}
