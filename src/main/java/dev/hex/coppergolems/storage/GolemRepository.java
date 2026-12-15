package dev.hex.coppergolems.storage;

import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;

import java.io.File;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

public final class GolemRepository {
    private static final String UPSERT_GOLEM_SQL = """
            INSERT INTO golems (
                id, owner_uuid, world_name, x, y, z, crop_type, tier,
                path_a, path_b, path_c, oc_a, oc_b, oc_c, radius,
                chest_x, chest_y, chest_z, valid_tiles, cached_rate_per_sec,
                last_flushed_millis, fractional_remainder, internal_buffer_count, entity_uuid, role, linked_chests, overflow_accumulator,
                progress_a, progress_b, progress_c, essence_count
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            ON CONFLICT(id) DO UPDATE SET
                crop_type=excluded.crop_type,
                tier=excluded.tier,
                path_a=excluded.path_a,
                path_b=excluded.path_b,
                path_c=excluded.path_c,
                oc_a=excluded.oc_a,
                oc_b=excluded.oc_b,
                oc_c=excluded.oc_c,
                radius=excluded.radius,
                chest_x=excluded.chest_x,
                chest_y=excluded.chest_y,
                chest_z=excluded.chest_z,
                valid_tiles=excluded.valid_tiles,
                cached_rate_per_sec=excluded.cached_rate_per_sec,
                last_flushed_millis=excluded.last_flushed_millis,
                fractional_remainder=excluded.fractional_remainder,
                internal_buffer_count=excluded.internal_buffer_count,
                entity_uuid=excluded.entity_uuid,
                role=excluded.role,
                linked_chests=excluded.linked_chests,
                overflow_accumulator=excluded.overflow_accumulator,
                progress_a=excluded.progress_a,
                progress_b=excluded.progress_b,
                progress_c=excluded.progress_c,
                essence_count=excluded.essence_count
            """;

    private record GolemSnapshot(
            UUID id,
            UUID ownerUuid,
            String worldName,
            int x,
            int y,
            int z,
            String cropType,
            int tier,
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
            String entityUuid,
            String role,
            String linkedChests,
            int overflowAccumulator,
            int progressA,
            int progressB,
            int progressC,
            int essenceCount
    ) {
        static GolemSnapshot from(GolemData g) {
            StringBuilder sb = new StringBuilder();
            for (GolemData.ChestPos pos : g.getLinkedChests()) {
                if (!sb.isEmpty()) sb.append(';');
                sb.append(pos.x()).append(',').append(pos.y()).append(',').append(pos.z());
            }
            return new GolemSnapshot(
                    g.getId(),
                    g.getOwnerUuid(),
                    g.getWorldName(),
                    g.getX(),
                    g.getY(),
                    g.getZ(),
                    g.getCropType().name(),
                    g.getPathA() + g.getPathB() + g.getPathC(),
                    g.getPathA(),
                    g.getPathB(),
                    g.getPathC(),
                    g.getOcA(),
                    g.getOcB(),
                    g.getOcC(),
                    g.getRadius(),
                    g.getChestX(),
                    g.getChestY(),
                    g.getChestZ(),
                    g.getValidTiles(),
                    g.getCachedRatePerSec(),
                    g.getLastFlushedMillis(),
                    g.getFractionalRemainder(),
                    g.getInternalBufferCount(),
                    g.getEntityUuid() != null ? g.getEntityUuid().toString() : null,
                    g.getRole().name(),
                    sb.toString(),
                    g.getOverflowAccumulator(),
                    g.getProgressA(),
                    g.getProgressB(),
                    g.getProgressC(),
                    g.getEssenceCount()
            );
        }
    }

    private final File dbFile;
    private final String jdbcUrl;
    private final Object dbLock = new Object();
    private final ConcurrentHashMap<UUID, GolemSnapshot> pendingSaves = new ConcurrentHashMap<>();
    private final Set<UUID> pendingDeletes = ConcurrentHashMap.newKeySet();
    private final ConcurrentHashMap<UUID, Long> pendingShards = new ConcurrentHashMap<>();
    private final AtomicBoolean flushScheduled = new AtomicBoolean(false);
    private ExecutorService dbExecutor;
    private Connection connection;
    private volatile boolean closed;

    public GolemRepository(File dbFile) {
        this.dbFile = dbFile;
        this.jdbcUrl = "jdbc:sqlite:" + dbFile.getAbsolutePath();
    }

    public void init() throws SQLException {
        File parent = dbFile.getParentFile();
        if (parent != null && !parent.exists()) {
            parent.mkdirs();
        }
        connection = DriverManager.getConnection(jdbcUrl);
        closed = false;
        dbExecutor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "CopperGolems-DB");
            t.setDaemon(true);
            return t;
        });
        try (Statement st = connection.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA synchronous=NORMAL;");
            st.execute("""
                CREATE TABLE IF NOT EXISTS golems (
                    id TEXT PRIMARY KEY,
                    owner_uuid TEXT NOT NULL,
                    world_name TEXT NOT NULL,
                    x INTEGER NOT NULL,
                    y INTEGER NOT NULL,
                    z INTEGER NOT NULL,
                    crop_type TEXT NOT NULL,
                    tier INTEGER NOT NULL DEFAULT 0,
                    path_a INTEGER NOT NULL DEFAULT 0,
                    path_b INTEGER NOT NULL DEFAULT 0,
                    path_c INTEGER NOT NULL DEFAULT 0,
                    oc_a INTEGER NOT NULL DEFAULT 0,
                    oc_b INTEGER NOT NULL DEFAULT 0,
                    oc_c INTEGER NOT NULL DEFAULT 0,
                    radius INTEGER NOT NULL,
                    chest_x INTEGER,
                    chest_y INTEGER,
                    chest_z INTEGER,
                    valid_tiles INTEGER NOT NULL,
                    cached_rate_per_sec REAL NOT NULL,
                    last_flushed_millis INTEGER NOT NULL,
                    fractional_remainder REAL NOT NULL,
                    internal_buffer_count INTEGER NOT NULL,
                    entity_uuid TEXT
                );
                """);
            // Safe auto-migration for existing Phase 1/2 databases
            addColumnIfMissing(st, "path_a", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "path_b", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "path_c", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "oc_a", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "oc_b", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "oc_c", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "role", "TEXT NOT NULL DEFAULT 'HARVESTER'");
            addColumnIfMissing(st, "linked_chests", "TEXT");
            addColumnIfMissing(st, "overflow_accumulator", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "progress_a", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "progress_b", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "progress_c", "INTEGER NOT NULL DEFAULT 0");
            addColumnIfMissing(st, "essence_count", "INTEGER NOT NULL DEFAULT 0");

            st.execute("""
                CREATE TABLE IF NOT EXISTS shards (
                    player_uuid TEXT PRIMARY KEY,
                    balance INTEGER NOT NULL
                );
                """);
        }
    }

    private static void addColumnIfMissing(Statement st, String colName, String def) {
        try {
            st.execute("ALTER TABLE golems ADD COLUMN " + colName + " " + def);
        } catch (SQLException ignored) {
            // Column already exists
        }
    }

    public long getShards(UUID playerUuid) throws SQLException {
        Long pending = pendingShards.get(playerUuid);
        if (pending != null) {
            return pending;
        }
        synchronized (dbLock) {
            try (PreparedStatement ps = connection.prepareStatement("SELECT balance FROM shards WHERE player_uuid = ?")) {
                ps.setString(1, playerUuid.toString());
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getLong("balance") : 0L;
                }
            }
        }
    }

    public void setShards(UUID playerUuid, long balance) throws SQLException {
        long clamped = Math.max(0L, balance);
        pendingShards.remove(playerUuid);
        synchronized (dbLock) {
            try (PreparedStatement ps = connection.prepareStatement("""
                INSERT INTO shards (player_uuid, balance) VALUES (?, ?)
                ON CONFLICT(player_uuid) DO UPDATE SET balance = excluded.balance
                """)) {
                ps.setString(1, playerUuid.toString());
                ps.setLong(2, clamped);
                ps.executeUpdate();
            }
        }
    }

    public void setShardsAsync(UUID playerUuid, long balance) {
        if (closed) return;
        pendingShards.put(playerUuid, Math.max(0L, balance));
        scheduleFlush();
    }

    public List<GolemData> loadAll() throws SQLException {
        List<GolemData> result = new ArrayList<>();
        try (Statement st = connection.createStatement();
             ResultSet rs = st.executeQuery("SELECT * FROM golems")) {
            while (rs.next()) {
                UUID id = UUID.fromString(rs.getString("id"));
                UUID owner = UUID.fromString(rs.getString("owner_uuid"));
                String world = rs.getString("world_name");
                int x = rs.getInt("x");
                int y = rs.getInt("y");
                int z = rs.getInt("z");
                CropType crop = CropType.fromString(rs.getString("crop_type")).orElse(CropType.WHEAT);
                int pathA = rs.getInt("path_a");
                int pathB = rs.getInt("path_b");
                int pathC = rs.getInt("path_c");
                int ocA = rs.getInt("oc_a");
                int ocB = rs.getInt("oc_b");
                int ocC = rs.getInt("oc_c");
                int radius = rs.getInt("radius");
                Number cxNum = (Number) rs.getObject("chest_x");
                Number cyNum = (Number) rs.getObject("chest_y");
                Number czNum = (Number) rs.getObject("chest_z");
                Integer cx = cxNum != null ? cxNum.intValue() : null;
                Integer cy = cyNum != null ? cyNum.intValue() : null;
                Integer cz = czNum != null ? czNum.intValue() : null;
                int validTiles = rs.getInt("valid_tiles");
                double rate = rs.getDouble("cached_rate_per_sec");
                long lastFlushed = rs.getLong("last_flushed_millis");
                double rem = rs.getDouble("fractional_remainder");
                int buf = rs.getInt("internal_buffer_count");
                int overflowAcc = rs.getInt("overflow_accumulator");
                String entRaw = rs.getString("entity_uuid");
                UUID entUuid = null;
                if (entRaw != null) {
                    try { entUuid = UUID.fromString(entRaw); } catch (IllegalArgumentException ignored) {}
                }

                GolemData g = new GolemData(
                        id, owner, world, x, y, z,
                        crop, pathA, pathB, pathC, ocA, ocB, ocC, radius,
                        cx, cy, cz, validTiles, rate, lastFlushed, rem, buf, entUuid
                );
                g.setOverflowAccumulator(overflowAcc);
                g.setProgressA(rs.getInt("progress_a"));
                g.setProgressB(rs.getInt("progress_b"));
                g.setProgressC(rs.getInt("progress_c"));
                g.setEssenceCount(rs.getInt("essence_count"));
                String roleRaw = rs.getString("role");
                if ("SUPPORT".equalsIgnoreCase(roleRaw)) {
                    g.setRole(GolemData.Role.SUPPORT);
                }
                String multiRaw = rs.getString("linked_chests");
                if (multiRaw != null && !multiRaw.isBlank()) {
                    g.clearLinkedChests();
                    for (String part : multiRaw.split(";")) {
                        String[] coords = part.split(",");
                        if (coords.length == 3) {
                            try {
                                g.addLinkedChest(Integer.parseInt(coords[0]), Integer.parseInt(coords[1]), Integer.parseInt(coords[2]));
                            } catch (NumberFormatException ignored) {}
                        }
                    }
                }
                result.add(g);
            }
        }
        return result;
    }

    public void save(GolemData g) throws SQLException {
        pendingDeletes.remove(g.getId());
        pendingSaves.remove(g.getId());
        GolemSnapshot snap = GolemSnapshot.from(g);
        synchronized (dbLock) {
            try (PreparedStatement ps = connection.prepareStatement(UPSERT_GOLEM_SQL)) {
                bindSnapshot(ps, snap);
                ps.executeUpdate();
            }
        }
    }

    public void saveAsync(GolemData g) {
        if (closed) return;
        pendingDeletes.remove(g.getId());
        pendingSaves.put(g.getId(), GolemSnapshot.from(g));
        scheduleFlush();
    }

    public void delete(UUID id) throws SQLException {
        pendingSaves.remove(id);
        pendingDeletes.remove(id);
        synchronized (dbLock) {
            try (PreparedStatement ps = connection.prepareStatement("DELETE FROM golems WHERE id = ?")) {
                ps.setString(1, id.toString());
                ps.executeUpdate();
            }
        }
    }

    public void deleteAsync(UUID id) {
        if (closed) return;
        pendingSaves.remove(id);
        pendingDeletes.add(id);
        scheduleFlush();
    }

    private void scheduleFlush() {
        if (closed || dbExecutor == null) return;
        if (flushScheduled.compareAndSet(false, true)) {
            dbExecutor.execute(this::drainQueue);
        }
    }

    private void drainQueue() {
        try {
            flushPendingSync();
        } finally {
            flushScheduled.set(false);
            if (!closed && (!pendingSaves.isEmpty() || !pendingDeletes.isEmpty() || !pendingShards.isEmpty())) {
                scheduleFlush();
            }
        }
    }

    public void flushPendingSync() {
        if (connection == null) return;
        List<GolemSnapshot> saves = new ArrayList<>();
        for (Map.Entry<UUID, GolemSnapshot> entry : pendingSaves.entrySet()) {
            if (pendingSaves.remove(entry.getKey(), entry.getValue())) {
                saves.add(entry.getValue());
            }
        }
        List<UUID> deletes = new ArrayList<>();
        for (UUID id : pendingDeletes) {
            if (pendingDeletes.remove(id)) {
                deletes.add(id);
            }
        }
        List<Map.Entry<UUID, Long>> shards = new ArrayList<>();
        for (Map.Entry<UUID, Long> entry : pendingShards.entrySet()) {
            if (pendingShards.remove(entry.getKey(), entry.getValue())) {
                shards.add(entry);
            }
        }
        if (saves.isEmpty() && deletes.isEmpty() && shards.isEmpty()) {
            return;
        }
        synchronized (dbLock) {
            try {
                boolean prevAuto = connection.getAutoCommit();
                connection.setAutoCommit(false);
                try {
                    if (!saves.isEmpty()) {
                        try (PreparedStatement ps = connection.prepareStatement(UPSERT_GOLEM_SQL)) {
                            for (GolemSnapshot snap : saves) {
                                bindSnapshot(ps, snap);
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                    if (!deletes.isEmpty()) {
                        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM golems WHERE id = ?")) {
                            for (UUID id : deletes) {
                                ps.setString(1, id.toString());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                    if (!shards.isEmpty()) {
                        try (PreparedStatement ps = connection.prepareStatement("""
                            INSERT INTO shards (player_uuid, balance) VALUES (?, ?)
                            ON CONFLICT(player_uuid) DO UPDATE SET balance = excluded.balance
                            """)) {
                            for (var entry : shards) {
                                ps.setString(1, entry.getKey().toString());
                                ps.setLong(2, entry.getValue());
                                ps.addBatch();
                            }
                            ps.executeBatch();
                        }
                    }
                    connection.commit();
                } catch (SQLException e) {
                    try { connection.rollback(); } catch (SQLException ignored) {}
                    e.printStackTrace();
                } finally {
                    connection.setAutoCommit(prevAuto);
                }
            } catch (SQLException ignored) {}
        }
    }

    private static void bindSnapshot(PreparedStatement ps, GolemSnapshot s) throws SQLException {
        ps.setString(1, s.id().toString());
        ps.setString(2, s.ownerUuid().toString());
        ps.setString(3, s.worldName());
        ps.setInt(4, s.x());
        ps.setInt(5, s.y());
        ps.setInt(6, s.z());
        ps.setString(7, s.cropType());
        ps.setInt(8, s.tier());
        ps.setInt(9, s.pathA());
        ps.setInt(10, s.pathB());
        ps.setInt(11, s.pathC());
        ps.setInt(12, s.ocA());
        ps.setInt(13, s.ocB());
        ps.setInt(14, s.ocC());
        ps.setInt(15, s.radius());
        if (s.chestX() != null && s.chestY() != null && s.chestZ() != null) {
            ps.setInt(16, s.chestX());
            ps.setInt(17, s.chestY());
            ps.setInt(18, s.chestZ());
        } else {
            ps.setNull(16, Types.INTEGER);
            ps.setNull(17, Types.INTEGER);
            ps.setNull(18, Types.INTEGER);
        }
        ps.setInt(19, s.validTiles());
        ps.setDouble(20, s.cachedRatePerSec());
        ps.setLong(21, s.lastFlushedMillis());
        ps.setDouble(22, s.fractionalRemainder());
        ps.setInt(23, s.internalBufferCount());
        if (s.entityUuid() != null) {
            ps.setString(24, s.entityUuid());
        } else {
            ps.setNull(24, Types.VARCHAR);
        }
        ps.setString(25, s.role());
        ps.setString(26, s.linkedChests());
        ps.setInt(27, s.overflowAccumulator());
        ps.setInt(28, s.progressA());
        ps.setInt(29, s.progressB());
        ps.setInt(30, s.progressC());
        ps.setInt(31, s.essenceCount());
    }

    public void close() {
        closed = true;
        if (dbExecutor != null) {
            dbExecutor.shutdown();
            try {
                dbExecutor.awaitTermination(5, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        flushPendingSync();
        synchronized (dbLock) {
            if (connection != null) {
                try {
                    connection.close();
                } catch (SQLException ignored) {}
            }
        }
    }
}
