package dev.hex.coppergolems.model;

import org.bukkit.Material;

import java.util.Locale;
import java.util.Optional;

public enum CropType {
    WHEAT(Material.WHEAT, Material.WHEAT, 0.08, true, true, false, false),
    CARROT(Material.CARROTS, Material.CARROT, 0.12, true, true, false, false),
    POTATO(Material.POTATOES, Material.POTATO, 0.12, true, true, false, false),
    BEETROOT(Material.BEETROOTS, Material.BEETROOT, 0.08, true, true, false, false),
    NETHER_WART(Material.NETHER_WART, Material.NETHER_WART, 0.10, true, true, false, false),
    BAMBOO(Material.BAMBOO, Material.BAMBOO, 0.14, false, true, true, false),
    SUGAR_CANE(Material.SUGAR_CANE, Material.SUGAR_CANE, 0.10, false, false, true, false),
    CACTUS(Material.CACTUS, Material.CACTUS, 0.08, false, false, true, false),
    MELON(Material.ATTACHED_MELON_STEM, Material.MELON_SLICE, 0.14, false, false, false, true),
    PUMPKIN(Material.ATTACHED_PUMPKIN_STEM, Material.PUMPKIN, 0.06, false, false, false, true);

    private final Material cropBlock;
    private final Material dropMaterial;
    private final double defaultBaseRatePerTile;
    private final boolean ageableCrop;
    private final boolean bonemealable;
    private final boolean stalkCrop;
    private final boolean attachedStemCrop;
    private final String displayName;

    CropType(Material cropBlock, Material dropMaterial, double defaultBaseRatePerTile,
             boolean ageableCrop, boolean bonemealable, boolean stalkCrop, boolean attachedStemCrop) {
        this.cropBlock = cropBlock;
        this.dropMaterial = dropMaterial;
        this.defaultBaseRatePerTile = defaultBaseRatePerTile;
        this.ageableCrop = ageableCrop;
        this.bonemealable = bonemealable;
        this.stalkCrop = stalkCrop;
        this.attachedStemCrop = attachedStemCrop;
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

    public boolean isStalkCrop() {
        return stalkCrop;
    }

    public boolean isAttachedStemCrop() {
        return attachedStemCrop;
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
