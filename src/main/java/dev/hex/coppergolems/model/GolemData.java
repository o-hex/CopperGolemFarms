package dev.hex.coppergolems.model;

import dev.hex.coppergolems.math.UpgradeTree;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

public final class GolemData {
    public record ChestPos(int x, int y, int z) {
        public String key(String worldName) {
            return worldName + ":" + x + ":" + y + ":" + z;
        }
    }

    public enum Role {
        HARVESTER,
        SUPPORT
    }

    private final UUID id;
    private final UUID ownerUuid;
    private final String worldName;
    private final int x;
    private final int y;
    private final int z;

    private Role role;
    private CropType cropType;
    private int pathA;
    private int pathB;
    private int pathC;
    private int ocA;
    private int ocB;
    private int ocC;
    private int radius;

    private final List<ChestPos> linkedChests = new ArrayList<>();

    private int validTiles;
    private double overlapEfficiency = 1.0;
    private double supportMultiplier = 1.0;
    private double cachedRatePerSec;
    private long lastFlushedMillis;
    private double fractionalRemainder;
    private int internalBufferCount;
    private int overflowAccumulator;
    private int progressA;
    private int progressB;
    private int progressC;
    private int essenceCount;

    private UUID entityUuid;

    public GolemData(
            UUID id,
            UUID ownerUuid,
            String worldName,
            int x,
            int y,
            int z,
            CropType cropType,
            int pathA,
            int pathB,
            int pathC,
            int ocA,
            int ocB,
            int ocC,
            int radius,
            Integer chestX,
            Integer chestY,
            Integer chestZ,
            int validTiles,
            double cachedRatePerSec,
            long lastFlushedMillis,
            double fractionalRemainder,
            int internalBufferCount,
            UUID entityUuid
    ) {
        this.id = id;
        this.ownerUuid = ownerUuid;
        this.worldName = worldName;
        this.x = x;
        this.y = y;
        this.z = z;
        this.cropType = cropType;
        this.role = Role.HARVESTER;
        this.pathA = Math.max(0, pathA);
        this.pathB = Math.max(0, pathB);
        this.pathC = Math.max(0, pathC);
        this.ocA = Math.max(0, ocA);
        this.ocB = Math.max(0, ocB);
        this.ocC = Math.max(0, ocC);
        this.radius = radius;
        if (chestX != null && chestY != null && chestZ != null) {
            this.linkedChests.add(new ChestPos(chestX, chestY, chestZ));
        }
        this.validTiles = validTiles;
        this.cachedRatePerSec = cachedRatePerSec;
        this.lastFlushedMillis = lastFlushedMillis;
        this.fractionalRemainder = fractionalRemainder;
        this.internalBufferCount = internalBufferCount;
        this.entityUuid = entityUuid;
    }

    public UUID getId() { return id; }
    public UUID getOwnerUuid() { return ownerUuid; }
    public String getWorldName() { return worldName; }
    public int getX() { return x; }
    public int getY() { return y; }
    public int getZ() { return z; }

    public Role getRole() { return role; }
    public void setRole(Role role) { this.role = role != null ? role : Role.HARVESTER; }
    public boolean isSupport() { return role == Role.SUPPORT; }

    public double getOverlapEfficiency() { return overlapEfficiency; }
    public void setOverlapEfficiency(double overlapEfficiency) { this.overlapEfficiency = overlapEfficiency; }

    public double getSupportMultiplier() { return supportMultiplier; }
    public void setSupportMultiplier(double supportMultiplier) { this.supportMultiplier = supportMultiplier; }

    public CropType getCropType() { return cropType; }

    public int getEssenceCount() { return essenceCount; }
    public void setEssenceCount(int essenceCount) { this.essenceCount = Math.max(0, essenceCount); }
    public void addEssence(int delta) {
        if (delta > 0) this.essenceCount += delta;
    }
    public void setCropType(CropType cropType) { this.cropType = cropType; }

    public int getPathA() { return pathA; }
    public void setPathA(int pathA) { this.pathA = Math.max(0, pathA); }
    public int getPathB() { return pathB; }
    public void setPathB(int pathB) { this.pathB = Math.max(0, pathB); }
    public int getPathC() { return pathC; }
    public void setPathC(int pathC) { this.pathC = Math.max(0, pathC); }

    public int getOcA() { return ocA; }
    public void setOcA(int ocA) { this.ocA = Math.max(0, ocA); }
    public int getOcB() { return ocB; }
    public void setOcB(int ocB) { this.ocB = Math.max(0, ocB); }
    public int getOcC() { return ocC; }
    public void setOcC(int ocC) { this.ocC = Math.max(0, ocC); }

    public int getBaseLevel(UpgradeTree.Path path) {
        return switch (path) {
            case A -> pathA;
            case B -> pathB;
            case C -> pathC;
        };
    }

    public void setBaseLevel(UpgradeTree.Path path, int level) {
        switch (path) {
            case A -> setPathA(level);
            case B -> setPathB(level);
            case C -> setPathC(level);
        }
    }

    public int getOcLevel(UpgradeTree.Path path) {
        return switch (path) {
            case A -> ocA;
            case B -> ocB;
            case C -> ocC;
        };
    }

    public void setOcLevel(UpgradeTree.Path path, int level) {
        switch (path) {
            case A -> setOcA(level);
            case B -> setOcB(level);
            case C -> setOcC(level);
        }
    }

    public int getEffectiveA() { return pathA + ocA; }
    public int getEffectiveB() { return pathB + ocB; }
    public int getEffectiveC() { return pathC + ocC; }
    public int getTotalOverclocks() { return ocA + ocB + ocC; }

    public String getPathLabel() {
        return getEffectiveA() + "-" + getEffectiveB() + "-" + getEffectiveC();
    }

    public int getRadius() { return radius; }
    public void setRadius(int radius) { this.radius = Math.max(0, radius); }

    public int getIndexRadius() {
        return Math.max(radius, isSupport() ? 0 : UpgradeTree.chestHorizontalRange(getEffectiveC()));
    }

    public boolean hasLinkedChest() {
        return !linkedChests.isEmpty();
    }

    public List<ChestPos> getLinkedChests() {
        return Collections.unmodifiableList(linkedChests);
    }

    public void addLinkedChest(int cx, int cy, int cz) {
        ChestPos pos = new ChestPos(cx, cy, cz);
        if (!linkedChests.contains(pos)) {
            linkedChests.add(pos);
        }
    }

    public void removeLinkedChest(int cx, int cy, int cz) {
        linkedChests.remove(new ChestPos(cx, cy, cz));
    }

    public void clearLinkedChests() {
        linkedChests.clear();
    }

    public Integer getChestX() { return linkedChests.isEmpty() ? null : linkedChests.get(0).x(); }
    public Integer getChestY() { return linkedChests.isEmpty() ? null : linkedChests.get(0).y(); }
    public Integer getChestZ() { return linkedChests.isEmpty() ? null : linkedChests.get(0).z(); }

    public void setLinkedChest(Integer cx, Integer cy, Integer cz) {
        linkedChests.clear();
        if (cx != null && cy != null && cz != null) {
            linkedChests.add(new ChestPos(cx, cy, cz));
        }
    }

    public int getValidTiles() { return validTiles; }
    public void setValidTiles(int validTiles) { this.validTiles = validTiles; }

    public double getCachedRatePerSec() { return cachedRatePerSec; }
    public void setCachedRatePerSec(double cachedRatePerSec) { this.cachedRatePerSec = cachedRatePerSec; }

    public long getLastFlushedMillis() { return lastFlushedMillis; }
    public void setLastFlushedMillis(long lastFlushedMillis) { this.lastFlushedMillis = lastFlushedMillis; }

    public double getFractionalRemainder() { return fractionalRemainder; }
    public void setFractionalRemainder(double fractionalRemainder) { this.fractionalRemainder = fractionalRemainder; }

    public int getInternalBufferCount() { return internalBufferCount; }
    public void setInternalBufferCount(int internalBufferCount) { this.internalBufferCount = Math.max(0, internalBufferCount); }

    public int getOverflowAccumulator() { return overflowAccumulator; }
    public void setOverflowAccumulator(int overflowAccumulator) { this.overflowAccumulator = Math.max(0, overflowAccumulator); }

    public int getProgressA() { return progressA; }
    public int getProgressB() { return progressB; }
    public int getProgressC() { return progressC; }
    public void setProgressA(int v) { this.progressA = Math.max(0, v); }
    public void setProgressB(int v) { this.progressB = Math.max(0, v); }
    public void setProgressC(int v) { this.progressC = Math.max(0, v); }

    public int getUpgradeProgress(UpgradeTree.Path path) {
        return switch (path) {
            case A -> progressA;
            case B -> progressB;
            case C -> progressC;
        };
    }

    public void setUpgradeProgress(UpgradeTree.Path path, int value) {
        int clamped = Math.max(0, value);
        switch (path) {
            case A -> progressA = clamped;
            case B -> progressB = clamped;
            case C -> progressC = clamped;
        }
    }

    public void addUpgradeProgress(UpgradeTree.Path path, int delta) {
        if (delta <= 0) return;
        setUpgradeProgress(path, getUpgradeProgress(path) + delta);
    }

    public UUID getEntityUuid() { return entityUuid; }
    public void setEntityUuid(UUID entityUuid) { this.entityUuid = entityUuid; }

    public boolean containsBlock(String world, int bx, int by, int bz, int verticalRadius) {
        if (!this.worldName.equals(world)) {
            return false;
        }
        return Math.abs(bx - x) <= radius
                && Math.abs(bz - z) <= radius
                && Math.abs(by - y) <= verticalRadius;
    }

    public String chestKey() {
        return linkedChests.isEmpty() ? null : linkedChests.get(0).key(worldName);
    }
}
