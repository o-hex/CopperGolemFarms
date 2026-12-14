package dev.hex.coppergolems.storage;

import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;

import java.io.File;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

public final class GolemRepository {
    private final File dbFile;
    private final String jdbcUrl;
    private Connection connection;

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
        try (PreparedStatement ps = connection.prepareStatement("SELECT balance FROM shards WHERE player_uuid = ?")) {
            ps.setString(1, playerUuid.toString());
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? rs.getLong("balance") : 0L;
            }
        }
    }

    public void setShards(UUID playerUuid, long balance) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("""
            INSERT INTO shards (player_uuid, balance) VALUES (?, ?)
            ON CONFLICT(player_uuid) DO UPDATE SET balance = excluded.balance
            """)) {
            ps.setString(1, playerUuid.toString());
            ps.setLong(2, Math.max(0L, balance));
            ps.executeUpdate();
        }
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
        String sql = """
            INSERT INTO golems (
                id, owner_uuid, world_name, x, y, z, crop_type, tier,
                path_a, path_b, path_c, oc_a, oc_b, oc_c, radius,
                chest_x, chest_y, chest_z, valid_tiles, cached_rate_per_sec,
                last_flushed_millis, fractional_remainder, internal_buffer_count, entity_uuid, role, linked_chests, overflow_accumulator
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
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
                overflow_accumulator=excluded.overflow_accumulator
            """;
        try (PreparedStatement ps = connection.prepareStatement(sql)) {
            ps.setString(1, g.getId().toString());
            ps.setString(2, g.getOwnerUuid().toString());
            ps.setString(3, g.getWorldName());
            ps.setInt(4, g.getX());
            ps.setInt(5, g.getY());
            ps.setInt(6, g.getZ());
            ps.setString(7, g.getCropType().name());
            ps.setInt(8, g.getPathA() + g.getPathB() + g.getPathC());
            ps.setInt(9, g.getPathA());
            ps.setInt(10, g.getPathB());
            ps.setInt(11, g.getPathC());
            ps.setInt(12, g.getOcA());
            ps.setInt(13, g.getOcB());
            ps.setInt(14, g.getOcC());
            ps.setInt(15, g.getRadius());
            if (g.hasLinkedChest()) {
                ps.setInt(16, g.getChestX());
                ps.setInt(17, g.getChestY());
                ps.setInt(18, g.getChestZ());
            } else {
                ps.setNull(16, Types.INTEGER);
                ps.setNull(17, Types.INTEGER);
                ps.setNull(18, Types.INTEGER);
            }
            ps.setInt(19, g.getValidTiles());
            ps.setDouble(20, g.getCachedRatePerSec());
            ps.setLong(21, g.getLastFlushedMillis());
            ps.setDouble(22, g.getFractionalRemainder());
            ps.setInt(23, g.getInternalBufferCount());
            if (g.getEntityUuid() != null) {
                ps.setString(24, g.getEntityUuid().toString());
            } else {
                ps.setNull(24, Types.VARCHAR);
            }
            ps.setString(25, g.getRole().name());
            StringBuilder sb = new StringBuilder();
            for (GolemData.ChestPos pos : g.getLinkedChests()) {
                if (!sb.isEmpty()) sb.append(';');
                sb.append(pos.x()).append(',').append(pos.y()).append(',').append(pos.z());
            }
            ps.setString(26, sb.toString());
            ps.setInt(27, g.getOverflowAccumulator());
            ps.executeUpdate();
        }
    }

    public void delete(UUID id) throws SQLException {
        try (PreparedStatement ps = connection.prepareStatement("DELETE FROM golems WHERE id = ?")) {
            ps.setString(1, id.toString());
            ps.executeUpdate();
        }
    }

    public void close() {
        if (connection != null) {
            try {
                connection.close();
            } catch (SQLException ignored) {}
        }
    }
}
