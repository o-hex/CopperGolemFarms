package dev.hex.coppergolems.spatial;

import dev.hex.coppergolems.model.GolemData;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe, chunk-keyed spatial index for O(1) lookup of Golems whose radius intersects a chunk.
 */
public final class SpatialIndex {
    private record Bounds(String worldName, int minCx, int maxCx, int minCz, int maxCz) {}

    private final Map<String, Map<Long, Set<UUID>>> worldChunkMap = new ConcurrentHashMap<>();
    private final Map<UUID, Bounds> indexedBounds = new ConcurrentHashMap<>();
    private volatile int maxIndexedRadius;

    public static long chunkKey(int chunkX, int chunkZ) {
        return (((long) chunkX) << 32) | (chunkZ & 0xFFFFFFFFL);
    }

    public int getMaxIndexedRadius() {
        return maxIndexedRadius;
    }

    public synchronized void index(GolemData golem) {
        remove(golem);
        int r = golem.getIndexRadius();
        if (r > maxIndexedRadius) {
            maxIndexedRadius = r;
        }
        int minCx = (golem.getX() - r) >> 4;
        int maxCx = (golem.getX() + r) >> 4;
        int minCz = (golem.getZ() - r) >> 4;
        int maxCz = (golem.getZ() + r) >> 4;

        Map<Long, Set<UUID>> chunks = worldChunkMap.computeIfAbsent(golem.getWorldName(), k -> new ConcurrentHashMap<>());
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                chunks.computeIfAbsent(chunkKey(cx, cz), k -> ConcurrentHashMap.newKeySet()).add(golem.getId());
            }
        }
        indexedBounds.put(golem.getId(), new Bounds(golem.getWorldName(), minCx, maxCx, minCz, maxCz));
    }

    public synchronized void remove(GolemData golem) {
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
        return getCandidatesAtChunk(worldName, blockX >> 4, blockZ >> 4);
    }

    public Set<UUID> getCandidatesAtChunk(String worldName, int chunkX, int chunkZ) {
        Map<Long, Set<UUID>> chunks = worldChunkMap.get(worldName);
        if (chunks == null) {
            return Collections.emptySet();
        }
        Set<UUID> set = chunks.get(chunkKey(chunkX, chunkZ));
        return set != null ? Collections.unmodifiableSet(set) : Collections.emptySet();
    }

    public Set<UUID> getCandidatesInBox(String worldName, int minX, int maxX, int minZ, int maxZ) {
        Map<Long, Set<UUID>> chunks = worldChunkMap.get(worldName);
        if (chunks == null || chunks.isEmpty()) {
            return Collections.emptySet();
        }
        int minCx = minX >> 4;
        int maxCx = maxX >> 4;
        int minCz = minZ >> 4;
        int maxCz = maxZ >> 4;
        if (minCx == maxCx && minCz == maxCz) {
            return getCandidatesAtChunk(worldName, minCx, minCz);
        }
        Set<UUID> result = new HashSet<>();
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cz = minCz; cz <= maxCz; cz++) {
                Set<UUID> set = chunks.get(chunkKey(cx, cz));
                if (set != null) {
                    result.addAll(set);
                }
            }
        }
        return result;
    }
}
