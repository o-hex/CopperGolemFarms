package dev.hex.coppergolems.economy;

import dev.hex.coppergolems.storage.GolemRepository;

import java.sql.SQLException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class ShardManager {
    private final GolemRepository repository;
    private final Map<UUID, Long> cache = new HashMap<>();

    public ShardManager(GolemRepository repository) {
        this.repository = repository;
    }

    public synchronized long getShards(UUID playerUuid) {
        return cache.computeIfAbsent(playerUuid, id -> {
            try {
                return repository.getShards(id);
            } catch (SQLException e) {
                return 0L;
            }
        });
    }

    public synchronized void addShards(UUID playerUuid, long amount) {
        if (amount <= 0) return;
        long current = getShards(playerUuid);
        long next = (Long.MAX_VALUE - current < amount) ? Long.MAX_VALUE : current + amount;
        cache.put(playerUuid, next);
        try {
            repository.setShards(playerUuid, next);
        } catch (SQLException ignored) {}
    }

    public synchronized boolean spendShards(UUID playerUuid, long amount) {
        if (amount <= 0) return true;
        long current = getShards(playerUuid);
        if (current < amount) return false;
        long next = current - amount;
        cache.put(playerUuid, next);
        try {
            repository.setShards(playerUuid, next);
        } catch (SQLException ignored) {}
        return true;
    }
}
