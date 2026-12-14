package dev.hex.coppergolems.spatial;

import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.function.Consumer;
import java.util.function.Supplier;

public final class PlotScanner {

    private final Plugin plugin;
    private volatile int verticalRadius;
    private volatile long debounceTicks;
    private volatile Map<CropType, Double> cropBaseRates;
    private final Supplier<Collection<GolemData>> allGolemsSupplier;
    private final Consumer<GolemData> beforeScanCallback;
    private final Map<UUID, BukkitTask> pendingRescans = new HashMap<>();

    public PlotScanner(
            Plugin plugin,
            int verticalRadius,
            long debounceMs,
            Map<CropType, Double> cropBaseRates,
            Supplier<Collection<GolemData>> allGolemsSupplier,
            Consumer<GolemData> beforeScanCallback
    ) {
        this.plugin = plugin;
        this.verticalRadius = verticalRadius;
        this.debounceTicks = Math.max(1L, debounceMs / 50L);
        this.cropBaseRates = cropBaseRates;
        this.allGolemsSupplier = allGolemsSupplier;
        this.beforeScanCallback = beforeScanCallback;
    }

    public void updateSettings(int verticalRadius, long debounceMs, Map<CropType, Double> cropBaseRates) {
        this.verticalRadius = verticalRadius;
        this.debounceTicks = Math.max(1L, debounceMs / 50L);
        this.cropBaseRates = cropBaseRates;
    }

    public void scheduleDebouncedScan(
            GolemData golem,
            Consumer<GolemData> onScanned
    ) {
        UUID golemId = golem.getId();

        cancelPendingScan(golemId);

        if (!isRegistered(golem)) {
            return;
        }

        BukkitTask task = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            pendingRescans.remove(golemId);

            if (!isRegistered(golem)) {
                return;
            }

            if (beforeScanCallback != null && !golem.isSupport()) {
                beforeScanCallback.accept(golem);
            }

            scanNow(golem);

            if (onScanned != null && isRegistered(golem)) {
                onScanned.accept(golem);
            }
        }, debounceTicks);

        pendingRescans.put(golemId, task);
    }

    private boolean isRegistered(GolemData golem) {
        for (GolemData registered : allGolemsSupplier.get()) {
            if (registered == golem) {
                return true;
            }
        }

        return false;
    }

    /**
     * Scans a Golem's bounding box, computing Harvester Overlap
     * Penalty (1 / N^1.25 per shared tile) and Support Golem Aura stacking.
     */
    public void scanNow(GolemData golem) {
        Collection<GolemData> allGolems = allGolemsSupplier.get();

        // Support Golems don't harvest crops; they count Harvesters
        // in their aura (scaling vertically with Plot Mastery).
        if (golem.isSupport()) {
            int auraVy = UpgradeTree.cropVerticalRange(golem.getEffectiveB()) + 1;
            int boostedHarvesters = 0;

            for (GolemData other : allGolems) {
                if (!other.isSupport()
                        && golem.containsBlock(
                                other.getWorldName(),
                                other.getX(),
                                other.getY(),
                                other.getZ(),
                                auraVy
                        )) {
                    boostedHarvesters++;
                }
            }

            golem.setValidTiles(boostedHarvesters);
            golem.setOverlapEfficiency(1.0);
            golem.setSupportMultiplier(
                    1.0 + UpgradeTree.supportAuraBonus(golem.getEffectiveA())
            );
            golem.setCachedRatePerSec(0.0);
            return;
        }

        World world = Bukkit.getWorld(golem.getWorldName());

        if (world == null) {
            return;
        }

        int cropVy = Math.max(
                verticalRadius,
                UpgradeTree.cropVerticalRange(golem.getEffectiveB())
        );

        // Collect nearby intersecting Harvesters (for overlap math)
        // and covering Support Golems.
        List<GolemData> overlappingHarvesters = new ArrayList<>();
        List<Double> supportBonuses = new ArrayList<>();

        for (GolemData other : allGolems) {
            if (other.getId().equals(golem.getId())
                    || !other.getWorldName().equals(golem.getWorldName())) {
                continue;
            }

            if (other.isSupport()) {
                int otherAuraVy =
                        UpgradeTree.cropVerticalRange(other.getEffectiveB()) + 1;

                if (other.containsBlock(
                        golem.getWorldName(),
                        golem.getX(),
                        golem.getY(),
                        golem.getZ(),
                        otherAuraVy
                )) {
                    supportBonuses.add(
                            UpgradeTree.supportAuraBonus(other.getEffectiveA())
                    );
                }
            } else {
                int maxDist = golem.getRadius() + other.getRadius();

                int otherVy = Math.max(
                        verticalRadius,
                        UpgradeTree.cropVerticalRange(other.getEffectiveB())
                );

                if (Math.abs(other.getX() - golem.getX()) <= maxDist
                        && Math.abs(other.getZ() - golem.getZ()) <= maxDist
                        && Math.abs(other.getY() - golem.getY()) <= cropVy + otherVy) {
                    overlappingHarvesters.add(other);
                }
            }
        }

        Material expectedCrop = golem.getCropType().getCropBlock();
        int r = golem.getRadius();
        int valid = 0;
        double effectiveTiles = 0.0;

        for (int dx = -r; dx <= r; dx++) {
            for (int dz = -r; dz <= r; dz++) {
                for (int dy = -cropVy; dy <= cropVy; dy++) {
                    int bx = golem.getX() + dx;
                    int by = golem.getY() + dy;
                    int bz = golem.getZ() + dz;

                    Block block = world.getBlockAt(bx, by, bz);

                    if (block.getType() == expectedCrop) {
                        valid++;
                        int sharing = 1;

                        for (GolemData other : overlappingHarvesters) {
                            int otherVy = Math.max(
                                    verticalRadius,
                                    UpgradeTree.cropVerticalRange(other.getEffectiveB())
                            );

                            if (other.containsBlock(
                                    golem.getWorldName(),
                                    bx,
                                    by,
                                    bz,
                                    otherVy
                            )) {
                                sharing++;
                            }
                        }

                        effectiveTiles += UpgradeTree.overlapTileWeight(sharing);
                    }
                }
            }
        }

        double supportMult =
                UpgradeTree.combinedSupportMultiplier(supportBonuses);

        double overlapEff =
                valid > 0 ? effectiveTiles / valid : 1.0;

        double baseRate = cropBaseRates.getOrDefault(
                golem.getCropType(),
                golem.getCropType().getDefaultBaseRatePerTile()
        );

        golem.setValidTiles(valid);
        golem.setOverlapEfficiency(overlapEff);
        golem.setSupportMultiplier(supportMult);

        golem.setCachedRatePerSec(
                UpgradeTree.computeRatePerSec(
                        effectiveTiles,
                        baseRate,
                        golem.getEffectiveA(),
                        golem.getEffectiveB(),
                        supportMult
                )
        );
    }

    public void cancelAll() {
        for (BukkitTask task : pendingRescans.values()) {
            task.cancel();
        }

        pendingRescans.clear();
    }

    public void cancelPendingScan(UUID golemId) {
        BukkitTask task = pendingRescans.remove(golemId);

        if (task != null) {
            task.cancel();
        }
    }
}
