package dev.hex.coppergolems.spatial;

import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.util.SchedulerCompat;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Directional;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

public final class PlotScanner {

    private final Plugin plugin;
    private volatile int verticalRadius;
    private volatile long debounceTicks;
    private volatile Map<CropType, Double> cropBaseRates;
    private final SpatialIndex spatialIndex;
    private final Map<UUID, GolemData> golemsById;
    private final Consumer<GolemData> beforeScanCallback;
    private final Map<UUID, SchedulerCompat.TaskHandle> pendingRescans = new ConcurrentHashMap<>();

    public PlotScanner(
            Plugin plugin,
            int verticalRadius,
            long debounceMs,
            Map<CropType, Double> cropBaseRates,
            SpatialIndex spatialIndex,
            Map<UUID, GolemData> golemsById,
            Consumer<GolemData> beforeScanCallback
    ) {
        this.plugin = plugin;
        this.verticalRadius = verticalRadius;
        this.debounceTicks = Math.max(1L, debounceMs / 50L);
        this.cropBaseRates = cropBaseRates;
        this.spatialIndex = spatialIndex;
        this.golemsById = golemsById;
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
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) {
            return;
        }

        final SchedulerCompat.TaskHandle[] holder = new SchedulerCompat.TaskHandle[1];
        SchedulerCompat.TaskHandle task = SchedulerCompat.runAtRegionDelayed(
                plugin,
                world,
                golem.getX() >> 4,
                golem.getZ() >> 4,
                () -> {
                    pendingRescans.remove(golemId, holder[0]);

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
                },
                debounceTicks
        );
        holder[0] = task;

        pendingRescans.put(golemId, task);
    }

    private boolean isRegistered(GolemData golem) {
        return golemsById.get(golem.getId()) == golem;
    }

    /**
     * Scans a Golem's bounding box, computing Harvester Overlap
     * Penalty (1 / N^1.25 per shared tile) and Support Golem Aura stacking.
     */
    public void scanNow(GolemData golem) {
        int r = golem.getRadius();
        int searchPad = Math.max(r, spatialIndex.getMaxIndexedRadius()) + r + 2;
        Set<UUID> nearbyIds = spatialIndex.getCandidatesInBox(
                golem.getWorldName(),
                golem.getX() - searchPad,
                golem.getX() + searchPad,
                golem.getZ() - searchPad,
                golem.getZ() + searchPad
        );

        // Support Golems don't harvest crops; they count Harvesters
        // in their aura (scaling vertically with Plot Mastery).
        if (golem.isSupport()) {
            int auraVy = UpgradeTree.cropVerticalRange(golem.getEffectiveB()) + 1;
            int boostedHarvesters = 0;

            for (UUID otherId : nearbyIds) {
                GolemData other = golemsById.get(otherId);
                if (other != null && !other.isSupport()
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
        // and covering Support Golems using SpatialIndex instead of O(N) scan.
        List<GolemData> overlappingHarvesters = new ArrayList<>();
        List<Double> supportBonuses = new ArrayList<>();

        for (UUID otherId : nearbyIds) {
            if (otherId.equals(golem.getId())) {
                continue;
            }
            GolemData other = golemsById.get(otherId);
            if (other == null || !other.getWorldName().equals(golem.getWorldName())) {
                continue;
            }

            if (other.isSupport()) {
                int otherAuraVy = UpgradeTree.cropVerticalRange(other.getEffectiveB()) + 1;
                if (other.containsBlock(
                        golem.getWorldName(),
                        golem.getX(),
                        golem.getY(),
                        golem.getZ(),
                        otherAuraVy
                )) {
                    supportBonuses.add(UpgradeTree.supportAuraBonus(other.getEffectiveA()));
                }
            } else {
                int maxDist = r + other.getRadius();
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

        CropType cropType = golem.getCropType();
        Material expectedCrop = cropType.getCropBlock();
        int minX = golem.getX() - r;
        int maxX = golem.getX() + r;
        int minZ = golem.getZ() - r;
        int maxZ = golem.getZ() + r;
        int minY = Math.max(world.getMinHeight(), golem.getY() - cropVy);
        int maxY = Math.min(world.getMaxHeight() - 1, golem.getY() + cropVy);

        int overlapCount = overlappingHarvesters.size();
        int[] oMinX = overlapCount > 0 ? new int[overlapCount] : null;
        int[] oMaxX = overlapCount > 0 ? new int[overlapCount] : null;
        int[] oMinY = overlapCount > 0 ? new int[overlapCount] : null;
        int[] oMaxY = overlapCount > 0 ? new int[overlapCount] : null;
        int[] oMinZ = overlapCount > 0 ? new int[overlapCount] : null;
        int[] oMaxZ = overlapCount > 0 ? new int[overlapCount] : null;
        for (int i = 0; i < overlapCount; i++) {
            GolemData o = overlappingHarvesters.get(i);
            int or = o.getRadius();
            int ovy = Math.max(verticalRadius, UpgradeTree.cropVerticalRange(o.getEffectiveB()));
            oMinX[i] = o.getX() - or;
            oMaxX[i] = o.getX() + or;
            oMinY[i] = o.getY() - ovy;
            oMaxY[i] = o.getY() + ovy;
            oMinZ[i] = o.getZ() - or;
            oMaxZ[i] = o.getZ() + or;
        }

        int valid = 0;
        double effectiveTiles = 0.0;

        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            int xStart = Math.max(minX, cx << 4);
            int xEnd = Math.min(maxX, (cx << 4) + 15);
            for (int cz = minCz; cz <= maxCz; cz++) {
                if (!SchedulerCompat.isOwnedByCurrentRegion(world, cx, cz)) {
                    continue;
                }
                int zStart = Math.max(minZ, cz << 4);
                int zEnd = Math.min(maxZ, (cz << 4) + 15);
                Chunk chunk = world.getChunkAt(cx, cz);

                for (int bx = xStart; bx <= xEnd; bx++) {
                    int rx = bx & 15;
                    for (int bz = zStart; bz <= zEnd; bz++) {
                        int rz = bz & 15;
                        for (int by = minY; by <= maxY; by++) {
                            if (isValidCropTile(world, chunk, cropType, expectedCrop, bx, by, bz, rx, rz)) {
                                valid++;
                                if (overlapCount == 0) {
                                    continue;
                                }
                                int sharing = 1;
                                for (int i = 0; i < overlapCount; i++) {
                                    if (bx >= oMinX[i] && bx <= oMaxX[i]
                                            && bz >= oMinZ[i] && bz <= oMaxZ[i]
                                            && by >= oMinY[i] && by <= oMaxY[i]) {
                                        sharing++;
                                    }
                                }
                                effectiveTiles += UpgradeTree.overlapTileWeight(sharing);
                            }
                        }
                    }
                }
            }
        }

        if (overlapCount == 0) {
            effectiveTiles = valid;
        }

        double supportMult = UpgradeTree.combinedSupportMultiplier(supportBonuses);
        double overlapEff = valid > 0 ? effectiveTiles / valid : 1.0;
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

    private static final BlockFace[] CARDINAL_FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private static boolean isValidCropTile(
            World world,
            Chunk chunk,
            CropType cropType,
            Material expectedCrop,
            int bx,
            int by,
            int bz,
            int rx,
            int rz
    ) {
        if (chunk.getBlock(rx, by, rz).getType() != expectedCrop) {
            return false;
        }
        if (cropType == CropType.BAMBOO || cropType == CropType.SUGAR_CANE || cropType == CropType.CACTUS) {
            if (by <= world.getMinHeight()) {
                return false;
            }
            Material below = chunk.getBlock(rx, by - 1, rz).getType();
            return isValidVerticalBase(cropType, below);
        }
        if (cropType == CropType.MELON || cropType == CropType.PUMPKIN) {
            return hasAttachedStem(world, cropType, bx, by, bz);
        }
        return true;
    }

    /**
     * Bamboo/Sugar Cane/Cactus only count at the base block of each stalk so tall stalks never multiply tiles.
     */
    public static boolean isValidVerticalBase(CropType cropType, Material belowMaterial) {
        if (belowMaterial == cropType.getCropBlock()) {
            return false;
        }
        return cropType != CropType.BAMBOO || belowMaterial != Material.BAMBOO_SAPLING;
    }

    /**
     * Melon and Pumpkin blocks only count when an attached stem is directly facing that fruit block.
     */
    public static boolean hasAttachedStem(World world, CropType cropType, int bx, int by, int bz) {
        Material attachedStem = cropType == CropType.MELON
                ? Material.ATTACHED_MELON_STEM
                : Material.ATTACHED_PUMPKIN_STEM;
        for (BlockFace face : CARDINAL_FACES) {
            int nx = bx + face.getModX();
            int nz = bz + face.getModZ();
            if (!SchedulerCompat.isOwnedByCurrentRegion(world, nx >> 4, nz >> 4)) {
                continue;
            }
            Block neighbor = world.getBlockAt(nx, by, nz);
            if (neighbor.getType() == attachedStem
                    && neighbor.getBlockData() instanceof Directional dir
                    && isStemFacingTarget(face, dir.getFacing())) {
                return true;
            }
        }
        return false;
    }

    public static boolean isStemFacingTarget(BlockFace offsetFromFruitToStem, BlockFace stemFacing) {
        return stemFacing == offsetFromFruitToStem.getOppositeFace();
    }

    public void cancelAll() {
        for (SchedulerCompat.TaskHandle task : pendingRescans.values()) {
            task.cancel();
        }

        pendingRescans.clear();
    }

    public void cancelPendingScan(UUID golemId) {
        SchedulerCompat.TaskHandle task = pendingRescans.remove(golemId);

        if (task != null) {
            task.cancel();
        }
    }
}
