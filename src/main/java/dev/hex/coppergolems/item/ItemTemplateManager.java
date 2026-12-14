package dev.hex.coppergolems.item;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Manages customizable item templates stored in items.yml.
 * Preserves full 1.21.11 item NBT/Data Components via Base64 serialization while allowing
 * editable MiniMessage display names & dynamic lore with {placeholder} substitution.
 */
public final class ItemTemplateManager {
    public static final String ID_GOLEM = "golem_item";
    public static final String ID_PRIME_SEED = "prime_seed";
    public static final String ID_WRENCH = "wrench";

    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final Plugin plugin;
    private final File file;
    private YamlConfiguration config;

    public ItemTemplateManager(Plugin plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "items.yml");
    }

    public void load() {
        if (!file.exists()) {
            plugin.saveResource("items.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(file);
    }

    public void reload() {
        config = YamlConfiguration.loadConfiguration(file);
    }

    /**
     * Saves the player's held ItemStack (full 1.21.11 NBT/components + readable name/lore) under the given template ID.
     */
    public void saveFromItem(String id, ItemStack held) throws IOException {
        String key = id.trim().toLowerCase(Locale.ROOT);
        ItemStack single = held.clone();
        single.setAmount(1);

        String base64 = Base64.getEncoder().encodeToString(single.serializeAsBytes());
        ConfigurationSection sec = config.createSection("items." + key);
        sec.set("material", single.getType().name());
        sec.set("raw-nbt-base64", base64);

        ItemMeta meta = single.getItemMeta();
        if (meta != null) {
            if (meta.hasDisplayName() && meta.displayName() != null) {
                sec.set("name", MM.serialize(meta.displayName()));
            }
            if (meta.hasLore() && meta.lore() != null) {
                List<String> loreLines = new ArrayList<>();
                for (Component line : meta.lore()) {
                    loreLines.add(MM.serialize(line));
                }
                sec.set("lore", loreLines);
            }
        }
        config.save(file);
    }

    public Set<String> getTemplateIds() {
        ConfigurationSection sec = config.getConfigurationSection("items");
        return sec != null ? sec.getKeys(false) : Collections.emptySet();
    }

    /**
     * Builds an ItemStack from a template ID, applying dynamic {placeholder} values to name & lore.
     */
    public ItemStack buildItem(String id, Material fallbackMaterial, int amount, Map<String, String> placeholders) {
        String key = id.trim().toLowerCase(Locale.ROOT);
        ConfigurationSection sec = config.getConfigurationSection("items." + key);

        ItemStack stack = null;
        if (sec != null) {
            String rawB64 = sec.getString("raw-nbt-base64");
            if (rawB64 != null && !rawB64.isBlank()) {
                try {
                    byte[] bytes = Base64.getDecoder().decode(rawB64);
                    stack = ItemStack.deserializeBytes(bytes);
                } catch (Exception e) {
                    plugin.getLogger().warning("Failed to deserialize raw-nbt-base64 for item '" + key + "': " + e.getMessage());
                }
            }
            if (stack == null || stack.getType().isAir()) {
                String matName = sec.getString("material", fallbackMaterial.name());
                Material mat = Material.matchMaterial(matName);
                Material chosen = (mat != null && !mat.isAir() && mat.isItem()) ? mat : fallbackMaterial;
                stack = new ItemStack(chosen);
            }
        } else {
            stack = new ItemStack(fallbackMaterial);
        }

        stack.setAmount(Math.max(1, amount));

        if (sec != null) {
            ItemMeta meta = stack.getItemMeta();
            if (meta != null) {
                String nameTpl = sec.getString("name");
                if (nameTpl != null && !nameTpl.isBlank()) {
                    meta.displayName(MM.deserialize(applyPlaceholders(nameTpl, placeholders))
                            .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                }
                if (sec.contains("lore")) {
                    List<String> rawLore = sec.getStringList("lore");
                    List<Component> lore = new ArrayList<>(rawLore.size());
                    for (String line : rawLore) {
                        lore.add(MM.deserialize(applyPlaceholders(line, placeholders))
                                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
                    }
                    meta.lore(lore);
                }
                stack.setItemMeta(meta);
            }
        }
        return stack;
    }

    private static String applyPlaceholders(String text, Map<String, String> placeholders) {
        if (placeholders == null || placeholders.isEmpty()) return text;
        String out = text;
        for (var entry : placeholders.entrySet()) {
            out = out.replace("{" + entry.getKey() + "}", entry.getValue() != null ? entry.getValue() : "");
        }
        return out;
    }
}
