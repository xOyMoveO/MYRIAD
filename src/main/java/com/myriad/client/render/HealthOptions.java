package com.myriad.client.render;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import net.minecraft.client.Minecraft;

public final class HealthOptions {
    public enum Toggle { NUMBERS, LAST_HIT, TRAIL, SELF, RESOURCE }
    private static final Path FILE = Minecraft.getInstance().gameDirectory.toPath().resolve("config/myriad-health.properties");
    private static final Properties values = new Properties();
    static {
        if (Files.isRegularFile(FILE)) try (var input = Files.newInputStream(FILE)) {
            values.load(input);
        } catch (IOException | IllegalArgumentException ex) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot read health bar preferences", ex);
        }
    }
    private HealthOptions() {}
    public static boolean enabled(Toggle key) {
        return Boolean.parseBoolean(values.getProperty(key.name(), "true"));
    }
    public static int scale() {
        try { return Math.clamp(Integer.parseInt(values.getProperty("scale","100")), 70, 150); }
        catch (NumberFormatException ignored) { return 100; }
    }
    public static void toggle(Toggle key) { save(key.name(), String.valueOf(!enabled(key))); }
    public static void resize(int amount) { save("scale", String.valueOf(Math.clamp(scale() + amount, 70, 150))); }
    private static void save(String key, String value) {
        values.setProperty(key, value);
        try {
            Files.createDirectories(FILE.getParent());
            try (var out = Files.newOutputStream(FILE)) { values.store(out, null); }
        } catch (IOException ex) {
            com.mojang.logging.LogUtils.getLogger().warn("Cannot save health bar preferences", ex);
        }
    }
}
