package dev.hex.coppergolems.model;

import org.bukkit.Material;

import java.util.Locale;
import java.util.Optional;

public enum CropType {
    WHEAT(Material.WHEAT, Material.WHEAT, 0.08, true, true),
    CARROT(Material.CARROTS, Material.CARROT, 0.12, true, true),
    POTATO(Material.POTATOES, Material.POTATO, 0.12, true, true),
    BEETROOT(Material.BEETROOTS, Material.BEETROOT, 0.08, true, true),
    NETHER_WART(Material.NETHER_WART, Material.NETHER_WART, 0.10, true, true),
    BAMBOO(Material.BAMBOO, Material.BAMBOO, 0.14, false, true),
    SUGAR_CANE(Material.SUGAR_CANE, Material.SUGAR_CANE, 0.10, false, false),
    CACTUS(Material.CACTUS, Material.CACTUS, 0.08, false, false),
    MELON(Material.MELON, Material.MELON_SLICE, 0.14, false, false),
    PUMPKIN(Material.PUMPKIN, Material.PUMPKIN, 0.06, false, false);

    private final Material cropBlock;
    private final Material dropMaterial;
    private final double defaultBaseRatePerTile;
    private final boolean ageableCrop;
    private final boolean bonemealable;
    private final String displayName;

    CropType(Material cropBlock, Material dropMaterial, double defaultBaseRatePerTile, boolean ageableCrop, boolean bonemealable) {
        this.cropBlock = cropBlock;
        this.dropMaterial = dropMaterial;
        this.defaultBaseRatePerTile = defaultBaseRatePerTile;
        this.ageableCrop = ageableCrop;
        this.bonemealable = bonemealable;
        String raw = name().replace('_', ' ').toLowerCase(Locale.ROOT);
        this.displayName = Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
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

    public boolean isAgeableCrop() {
        return ageableCrop;
    }

    public boolean isBonemealable() {
        return bonemealable;
    }

    public String getDisplayName() {
        return displayName;
    }

    public static Optional<CropType> fromString(String raw) {
        if (raw == null || raw.isBlank()) {
            return Optional.empty();
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("SUGARCANE".equals(norm)) {
            return Optional.of(SUGAR_CANE);
        }
        if ("NETHERWART".equals(norm)) {
            return Optional.of(NETHER_WART);
        }
        try {
            return Optional.of(CropType.valueOf(norm));
        } catch (IllegalArgumentException ignored) {
            return Optional.empty();
        }
    }
}
