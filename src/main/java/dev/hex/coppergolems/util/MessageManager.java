package dev.hex.coppergolems.util;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.Map;

public final class MessageManager {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final File file;
    private YamlConfiguration config;

    public MessageManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "messages.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.saveResource("messages.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
    }

    public void reload() {
        config = YamlConfiguration.loadConfiguration(file);
    }

    public String getRaw(String path, String fallback) {
        return config.getString(path, fallback);
    }

    public Component get(String path, Map<String, String> placeholders) {
        String raw = config.getString(path, "<red>Missing message: " + path);
        if (placeholders != null) {
            for (var e : placeholders.entrySet()) {
                raw = raw.replace("{" + e.getKey() + "}", e.getValue() != null ? e.getValue() : "");
            }
        }
        return MM.deserialize(raw);
    }

    public Component get(String path) {
        return get(path, Map.of());
    }

    public void send(CommandSender target, String path, Map<String, String> placeholders) {
        target.sendMessage(get(path, placeholders));
    }

    public void send(CommandSender target, String path) {
        target.sendMessage(get(path));
    }

    public void sendActionBar(Player player, String path, Map<String, String> placeholders) {
        player.sendActionBar(get(path, placeholders));
    }
}
