package dev.hex.coppergolems.gui;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.Map;

public final class GuiConfig {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final File file;
    private YamlConfiguration config;

    public GuiConfig(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "gui.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.saveResource("gui.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
    }

    public void reload() {
        config = YamlConfiguration.loadConfiguration(file);
    }

    public Component get(String path, Map<String, String> placeholders) {
        String raw = config.getString(path, path);
        if (placeholders != null) {
            for (var e : placeholders.entrySet()) {
                raw = raw.replace("{" + e.getKey() + "}", e.getValue() != null ? e.getValue() : "");
            }
        }
        return MM.deserialize(raw).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    public Component get(String path) {
        return get(path, Map.of());
    }

    public java.util.List<Component> getList(String path, Map<String, String> placeholders) {
        java.util.List<String> rawList = config.getStringList(path);
        java.util.List<Component> out = new java.util.ArrayList<>(rawList.size());
        for (String line : rawList) {
            String s = line;
            if (placeholders != null) {
                for (var e : placeholders.entrySet()) {
                    s = s.replace("{" + e.getKey() + "}", e.getValue() != null ? e.getValue() : "");
                }
            }
            out.add(MM.deserialize(s).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        return out;
    }

    public java.util.List<Component> getList(String path) {
        return getList(path, Map.of());
    }

    public String getRaw(String path, String fallback) {
        return config.getString(path, fallback);
    }
}
