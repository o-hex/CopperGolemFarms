package dev.hex.coppergolems.spatial;

import dev.hex.coppergolems.model.GolemData;

import java.util.*;

/**
 * Chunk-keyed spatial index for O(1) lookup of Golems whose radius intersects a chunk.
 */
public final class SpatialIndex {
    private final Map<String, Map<Long, Set<UUID>>> worldChunkMap = new HashMap<>();

    public static long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public void index(GolemData golem) {
        int minCx = (golem.getX() - golem.getRadius()) >> 4;
        int maxCx = (golem.getX() + golem.getRadius()) >> 4;
        int minCz = (golem.getZ() - golem.getRadius()) >> 4;
        int maxCz = (golem.getZ() + golem.getRadius()) >> 4;

        Map<Long, Set<UUID>> chunks = worldChunkMap.computeIfAbsent(golem.getWorldName(), k -> new HashMap<>());
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks.computeIfAbsent(chunkKey(cx, cz), k -> new HashSet<>()).add(golem.getId());
            }
        }
    }

    public void remove(GolemData golem) {
        Map<Long, Set<UUID>> chunks = worldChunkMap.get(golem.getWorldName());
        if (chunks == null) return;

        int minCx = (golem.getX() - golem.getRadius()) >> 4;
        int maxCx = (golem.getX() + golem.getRadius()) >> 4;
        int minCz = (golem.getZ() - golem.getRadius()) >> 4;
        int maxCz = (golem.getZ() + golem.getRadius()) >> 4;

        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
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
        return set != null ? set : Collections.emptySet();
    }
}
