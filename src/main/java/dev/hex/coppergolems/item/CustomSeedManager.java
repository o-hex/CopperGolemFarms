package dev.hex.coppergolems.item;

import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

public final class CustomSeedManager {
    private final NamespacedKey keySeedCrop;
    private final ItemTemplateManager itemTemplates;
    private volatile double dropChance;

    public CustomSeedManager(Plugin plugin, ItemTemplateManager itemTemplates, double dropChance) {
        this.keySeedCrop = new NamespacedKey(plugin, "prime_seed_crop");
        this.itemTemplates = itemTemplates;
        this.dropChance = Math.max(0.0, Math.min(1.0, dropChance));
    }

    public boolean rollDrop() {
        return ThreadLocalRandom.current().nextDouble() < dropChance;
    }

    public double getDropChance() {
        return dropChance;
    }

    public void setDropChance(double dropChance) {
        this.dropChance = Math.max(0.0, Math.min(1.0, dropChance));
    }

    public ItemStack createSeed(CropType crop, int amount) {
        Material fallback = switch (crop) {
            case WHEAT -> Material.WHEAT_SEEDS;
            case CARROT -> Material.CARROT;
            case POTATO -> Material.POTATO;
            case BEETROOT -> Material.BEETROOT_SEEDS;
            case NETHER_WART -> Material.NETHER_WART;
            case BAMBOO -> Material.BAMBOO;
            case SUGAR_CANE -> Material.SUGAR_CANE;
            case CACTUS -> Material.CACTUS;
            case MELON -> Material.MELON_SEEDS;
            case PUMPKIN -> Material.PUMPKIN_SEEDS;
        };
        String niceCrop = TextUtil.formatCropName(crop);

        ItemStack item = itemTemplates.buildItem(
                ItemTemplateManager.ID_PRIME_SEED,
                fallback,
                Math.max(1, amount),
                Map.of("crop", niceCrop)
        );
        ItemMeta meta = item.getItemMeta();
        if (!meta.hasEnchants()) {
            meta.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        meta.getPersistentDataContainer().set(keySeedCrop, PersistentDataType.STRING, crop.name());
        item.setItemMeta(meta);
        return item;
    }

    public Optional<CropType> getSeedCrop(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return Optional.empty();
        String raw = item.getItemMeta().getPersistentDataContainer().get(keySeedCrop, PersistentDataType.STRING);
        return CropType.fromString(raw);
    }

    public boolean isCustomSeed(ItemStack item) {
        return getSeedCrop(item).isPresent();
    }

    public int countSeeds(Player player, CropType crop) {
        int total = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (getSeedCrop(item).map(c -> c == crop).orElse(false)) {
                total += item.getAmount();
            }
        }
        return total;
    }

    public boolean consumeSeeds(Player player, CropType crop, int needed) {
        if (countSeeds(player, crop) < needed) {
            return false;
        }
        int remaining = needed;
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (getSeedCrop(item).map(c -> c == crop).orElse(false)) {
                int take = Math.min(remaining, item.getAmount());
                item.setAmount(item.getAmount() - take);
                if (item.getAmount() <= 0) {
                    contents[i] = null;
                }
                remaining -= take;
            }
        }
        player.getInventory().setContents(contents);
        return true;
    }

    public static Optional<CropType> cropFromBlockMaterial(Material mat) {
        for (CropType crop : CropType.values()) {
            if (crop.getCropBlock() == mat) {
                return Optional.of(crop);
            }
        }
        return Optional.empty();
    }
}
