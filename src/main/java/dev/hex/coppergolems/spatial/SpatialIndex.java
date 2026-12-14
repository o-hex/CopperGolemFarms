package dev.hex.coppergolems.spatial;

import dev.hex.coppergolems.model.GolemData;

import java.util.*;

/**
 * Chunk-keyed spatial index for O(1) lookup of Golems whose radius intersects a chunk.
 */
public final class SpatialIndex {
    private record Bounds(String worldName, int minCx, int maxCx, int minCz, int maxCz) {}

    private final Map<String, Map<Long, Set<UUID>>> worldChunkMap = new HashMap<>();
    private final Map<UUID, Bounds> indexedBounds = new HashMap<>();

    public static long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public void index(GolemData golem) {
        remove(golem);
        int r = golem.getIndexRadius();
        int minCx = (golem.getX() - r) >> 4;
        int maxCx = (golem.getX() + r) >> 4;
        int minCz = (golem.getZ() - r) >> 4;
        int maxCz = (golem.getZ() + r) >> 4;

        Map<Long, Set<UUID>> chunks = worldChunkMap.computeIfAbsent(golem.getWorldName(), k -> new HashMap<>());
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks.computeIfAbsent(chunkKey(cx, cz), k -> new HashSet<>()).add(golem.getId());
            }
        }
        indexedBounds.put(golem.getId(), new Bounds(golem.getWorldName(), minCx, maxCx, minCz, maxCz));
    }

    public void remove(GolemData golem) {
        Bounds prev = indexedBounds.remove(golem.getId());
        if (prev == null) return;
        Map<Long, Set<UUID>> chunks = worldChunkMap.get(prev.worldName());
        if (chunks == null) return;

        for (int cx = prev.minCx(); cx <= prev.maxCx(); cx++) {
            for (int cz = prev.minCz(); cz <= prev.maxCz(); cz++) {
                long key = chunkKey(cx, cz);
                Set<UUID> set = chunks.get(key);
                if (set != null) {
                    set.remove(golem.getId());
                    if (set.isEmpty()) {
                        chunks.remove(key);
                    }
                }
            }
        }
    }

    public Set<UUID> getCandidatesAtBlock(String worldName, int blockX, int blockZ) {
        Map<Long, Set<UUID>> chunks = worldChunkMap.get(worldName);
        if (chunks == null) {
            return Collections.emptySet();
        }
        Set<UUID> set = chunks.get(chunkKey(blockX >> 4, blockZ >> 4));
        return set != null ? Collections.unmodifiableSet(new HashSet<>(set)) : Collections.emptySet();
    }
}
