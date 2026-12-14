package dev.hex.coppergolems.model;

import org.bukkit.Material;

import java.util.Locale;
import java.util.Optional;

public enum CropType {
    WHEAT(Material.WHEAT, Material.WHEAT, 0.08),
    CARROT(Material.CARROTS, Material.CARROT, 0.12),
    POTATO(Material.POTATOES, Material.POTATO, 0.12),
    BEETROOT(Material.BEETROOTS, Material.BEETROOT, 0.08),
    NETHER_WART(Material.NETHER_WART, Material.NETHER_WART, 0.10);

    private final Material cropBlock;
    private final Material dropMaterial;
    private final double defaultBaseRatePerTile;

    CropType(Material cropBlock, Material dropMaterial, double defaultBaseRatePerTile) {
        this.cropBlock = cropBlock;
        this.dropMaterial = dropMaterial;
        this.defaultBaseRatePerTile = defaultBaseRatePerTile;
    }

    public Material getCropBlock() {
        return cropBlock;
    }

    public Material getDropMaterial() {
        return dropMaterial;
    }

    public double getDefaultBaseRatePerTile() {
        return defaultBaseRatePerTile;
    }

    public static Optional<CropType> fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(CropType.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
