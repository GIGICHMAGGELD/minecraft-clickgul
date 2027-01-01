package dev.clickgui;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

final class ModConfig {
    private static final Logger LOG = LoggerFactory.getLogger("ClickGUI");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final Path PATH = FabricLoader.getInstance().getConfigDir().resolve("clickgui.json");

    static final int MIN_SENSITIVITY = 1, MAX_SENSITIVITY = 5;
    static final int MIN_SCAN_DISTANCE = 2, MAX_SCAN_DISTANCE = 12;
    static final int GEODE_MARKER = 0xFFC68AFF;
    static final int ACTIVITY_MARKER = 0xFFFFAF50;
    static final int BOTH_MARKER = 0xFF58D9FF;

    boolean chunkFinder = false;
    int chunkSensitivity = 3;
    int chunkScanDistance = 5;
    boolean storage = false;
    boolean spawners = false;
    boolean chests = true;
    boolean hoppers = true;
    boolean shulkers = true;
    boolean throughWalls = false;
    int chestColor = 0xFFFFB454;
    int hopperColor = 0xFF58D9FF;
    int shulkerColor = 0xFFC388FF;
    int spawnerColor = 0xFFFF4847;
    int range = 64;
    float lineWidth = 2f;

    static ModConfig load() {
        if (Files.isRegularFile(PATH)) {
            try (var reader = Files.newBufferedReader(PATH)) {
                ModConfig config = GSON.fromJson(reader, ModConfig.class);
                if (config != null) {
                    config.sanitize();
                    return config;
                }
            } catch (IOException | JsonParseException e) {
                LOG.warn("Could not read ClickGUI preferences; using defaults.", e);
            }
        }
        return new ModConfig();
    }

    void save() {
        sanitize();
        Path tmp = null;
        try {
            Files.createDirectories(PATH.getParent());
            tmp = Files.createTempFile(PATH.getParent(), "clickgui-", ".tmp");
            try (var writer = Files.newBufferedWriter(tmp)) {
                GSON.toJson(this, writer);
            }
            try {
                Files.move(tmp, PATH, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, PATH, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            LOG.warn("Could not save ClickGUI preferences.", e);
        } finally {
            if (tmp != null) {
                try { Files.deleteIfExists(tmp); }
                catch (IOException e) { LOG.debug("Could not remove temporary preferences.", e); }
            }
        }
    }

    private void sanitize() {
        chunkSensitivity = Math.clamp(chunkSensitivity, MIN_SENSITIVITY, MAX_SENSITIVITY);
        chunkScanDistance = Math.clamp(chunkScanDistance, MIN_SCAN_DISTANCE, MAX_SCAN_DISTANCE);
        range = Math.clamp(range, 8, 128);
        lineWidth = Float.isFinite(lineWidth) ? Math.clamp(lineWidth, 1f, 6f) : 2f;
    }
}
