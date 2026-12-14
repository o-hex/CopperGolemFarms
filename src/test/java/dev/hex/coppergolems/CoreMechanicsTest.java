package dev.hex.coppergolems;

import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.math.ProductionMath;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.placeholder.GolemPlaceholderExpansion;
import dev.hex.coppergolems.spatial.SpatialIndex;
import dev.hex.coppergolems.storage.GolemRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CoreMechanicsTest {

    @Test
    void testProductionMathAndRemainder() {
        double rate = UpgradeTree.computeRatePerSec(24, 0.08, 0, 0); // 1.92 items/sec
        assertEquals(1.92, rate, 1e-6);

        var r1 = ProductionMath.computeProduced(1000, rate, 0.0);
        assertEquals(1, r1.wholeItems());
        assertEquals(0.92, r1.newRemainder(), 1e-6);

        var r2 = ProductionMath.computeProduced(1000, rate, r1.newRemainder());
        assertEquals(2, r2.wholeItems());
        assertEquals(0.84, r2.newRemainder(), 1e-6);
    }

    @Test
    void testBtd6CrosspathRules() {
        // Fresh 0-0-0 can upgrade any path
        assertTrue(UpgradeTree.canUpgradeNormal(0, 0, 0, UpgradeTree.Path.A));
        assertTrue(UpgradeTree.canUpgradeNormal(0, 0, 0, UpgradeTree.Path.B));
        assertTrue(UpgradeTree.canUpgradeNormal(0, 0, 0, UpgradeTree.Path.C));

        // 2-1-0 locks Path C
        assertTrue(UpgradeTree.canUpgradeNormal(2, 1, 0, UpgradeTree.Path.A));
        assertTrue(UpgradeTree.canUpgradeNormal(2, 1, 0, UpgradeTree.Path.B));
        assertFalse(UpgradeTree.canUpgradeNormal(2, 1, 0, UpgradeTree.Path.C));

        // 3-2-0 allows A up to 5, locks B at 2 and C at 0
        assertTrue(UpgradeTree.canUpgradeNormal(3, 2, 0, UpgradeTree.Path.A));
        assertFalse(UpgradeTree.canUpgradeNormal(3, 2, 0, UpgradeTree.Path.B));
        assertFalse(UpgradeTree.canUpgradeNormal(3, 2, 0, UpgradeTree.Path.C));

        // 5-2-0 is fully maxed base
        assertTrue(UpgradeTree.isMaxedBase(5, 2, 0));
        assertFalse(UpgradeTree.canUpgradeNormal(5, 2, 0, UpgradeTree.Path.A));
    }

    @Test
    void testOverclockExponentialCostAndOdds() {
        long c0 = UpgradeTree.overclockShardCost(0);
        long c1 = UpgradeTree.overclockShardCost(1);
        long c2 = UpgradeTree.overclockShardCost(2);
        assertTrue(c1 > c0 * 2);
        assertTrue(c2 > c1 * 2);

        double p0 = UpgradeTree.overclockSuccessChance(0);
        double p3 = UpgradeTree.overclockSuccessChance(3);
        assertTrue(p3 < p0);
        assertTrue(UpgradeTree.overclockSuccessChance(20) >= 0.08);
    }

    @Test
    void testSpatialIndexChunkLookupAndRemoval() {
        SpatialIndex index = new SpatialIndex();
        UUID id = UUID.randomUUID();
        GolemData golem = new GolemData(
                id, UUID.randomUUID(), "world", 15, 64, 15,
                CropType.WHEAT, 0, 0, 0, 0, 0, 0, 2, null, null, null,
                0, 0.0, 0L, 0.0, 0, null
        );
        index.index(golem);

        assertTrue(index.getCandidatesAtBlock("world", 15, 15).contains(id));
        assertTrue(index.getCandidatesAtBlock("world", 17, 17).contains(id));
        assertTrue(index.getCandidatesAtBlock("world", 100, 100).isEmpty());

        index.remove(golem);
        assertTrue(index.getCandidatesAtBlock("world", 15, 15).isEmpty());
        assertTrue(index.getCandidatesAtBlock("world", 17, 17).isEmpty());
    }

    @Test
    void testSpatialIndexCoversPathCChestRangeAndCleansUpOnReindex() {
        SpatialIndex index = new SpatialIndex();
        UUID id = UUID.randomUUID();
        GolemData golem = new GolemData(
                id, UUID.randomUUID(), "world", 12, 64, 15,
                CropType.WHEAT, 0, 0, 5, 0, 0, 0, 2, null, null, null,
                0, 0.0, 0L, 0.0, 0, null
        );
        index.index(golem);

        // Path C=5 gives chest horizontal range 7 -> x=19 (chunk 1) must be indexed even though crop radius=2
        assertTrue(index.getCandidatesAtBlock("world", 19, 15).contains(id));

        // Shrink Path C back to 0 and re-index; stale chunk 1 entry must be removed
        golem.setPathC(0);
        index.index(golem);
        assertFalse(index.getCandidatesAtBlock("world", 19, 15).contains(id));
        assertTrue(index.getCandidatesAtBlock("world", 12, 15).contains(id));
    }

    @Test
    void testGlobalBoostRejectsNonFiniteAndUsesMaxForOverlaps() {
        GlobalBoostManager boost = new GlobalBoostManager();
        boost.activateBoost(Double.NaN, 60_000L);
        boost.activateBoost(Double.POSITIVE_INFINITY, 60_000L);
        boost.activateBoost(0.5, 60_000L);
        assertEquals(1.0, boost.getCurrentMultiplier(), 1e-9);

        long t0 = System.currentTimeMillis();
        boost.activateBoost(2.0, 10_000L);
        boost.activateBoost(3.0, 10_000L);
        long t1 = System.currentTimeMillis();
        assertEquals(3.0, boost.getCurrentMultiplier(), 1e-9);

        // Over a 10s interval inside the active boost window, effective elapsed should be ~3x (30s), not 4x (40s)
        long effective = boost.computeEffectiveElapsedMillis(t1, t1 + 5_000L);
        assertEquals(15_000L, effective, 200L);
        assertTrue(t1 >= t0);
    }

    @Test
    void testProductionMathNonFiniteAndLargeElapsed() {
        var nanRate = ProductionMath.computeProduced(10_000L, Double.NaN, 0.5);
        assertEquals(0L, nanRate.wholeItems());
        assertEquals(0.5, nanRate.newRemainder(), 1e-9);

        var negTime = ProductionMath.computeProduced(-500L, 2.0, Double.NaN);
        assertEquals(0L, negTime.wholeItems());
        assertEquals(0.0, negTime.newRemainder(), 1e-9);

        // 100 items/s for 300 days > Integer.MAX_VALUE (~2.59e9)
        var huge = ProductionMath.computeProduced(300L * 86_400L * 1000L, 100.0, 0.0);
        assertTrue(huge.wholeItems() > Integer.MAX_VALUE);
    }

    @Test
    void testRepositoryAndShardPersistence(@TempDir Path tempDir) throws Exception {
        GolemRepository repo = new GolemRepository(tempDir.resolve("nested/golems.db").toFile());
        repo.init();
        try {
            UUID golemId = UUID.randomUUID();
            UUID ownerId = UUID.randomUUID();
            GolemData golem = new GolemData(
                    golemId, ownerId, "world", 10, 64, -20,
                    CropType.NETHER_WART, 2, 0, 5, 1, 0, 0, 2,
                    11, 64, -20, 18, 4.5, 123456789L, 0.25, 120, null
            );
            golem.addLinkedChest(12, 64, -20);
            golem.setOverflowAccumulator(47);
            repo.save(golem);

            var loaded = repo.loadAll();
            assertEquals(1, loaded.size());
            GolemData g = loaded.get(0);
            assertEquals(golemId, g.getId());
            assertEquals(CropType.NETHER_WART, g.getCropType());
            assertEquals(2, g.getLinkedChests().size());
            assertEquals(47, g.getOverflowAccumulator());
            assertEquals(120, g.getInternalBufferCount());

            ShardManager shards = new ShardManager(repo);
            assertEquals(0L, shards.getShards(ownerId));
            shards.addShards(ownerId, 250L);
            assertTrue(shards.spendShards(ownerId, 100L));
            assertFalse(shards.spendShards(ownerId, 200L));
            assertEquals(150L, repo.getShards(ownerId));

            shards.addShards(ownerId, Long.MAX_VALUE);
            assertEquals(Long.MAX_VALUE, shards.getShards(ownerId));
        } finally {
            repo.close();
        }
    }

    @Test
    void testAsyncBatchedRepositoryFlushOnCloseAndSpatialBoxLookup(@TempDir Path tempDir) throws Exception {
        var dbFile = tempDir.resolve("async.db").toFile();
        GolemRepository repo = new GolemRepository(dbFile);
        repo.init();
        UUID id1 = UUID.randomUUID();
        UUID id2 = UUID.randomUUID();
        UUID owner = UUID.randomUUID();

        GolemData g1 = new GolemData(id1, owner, "world", 0, 64, 0, CropType.WHEAT,
                5, 2, 0, 1, 0, 0, 6, null, null, null, 25, 3.2, 1000L, 0.1, 10, null);
        GolemData g2 = new GolemData(id2, owner, "world", 40, 64, 40, CropType.CARROT,
                0, 0, 0, 0, 0, 0, 2, null, null, null, 5, 0.5, 1000L, 0.0, 0, null);

        repo.saveAsync(g1);
        repo.saveAsync(g2);
        repo.deleteAsync(id2);
        repo.setShardsAsync(owner, 999L);
        repo.close();

        // Reopen and verify coalesced async batch committed cleanly before close
        GolemRepository verifyRepo = new GolemRepository(dbFile);
        verifyRepo.init();
        try {
            var all = verifyRepo.loadAll();
            assertEquals(1, all.size());
            assertEquals(id1, all.get(0).getId());
            assertEquals(999L, verifyRepo.getShards(owner));
        } finally {
            verifyRepo.close();
        }

        // SpatialIndex box query + LUT parity
        SpatialIndex idx = new SpatialIndex();
        idx.index(g1);
        idx.index(g2);
        assertTrue(idx.getCandidatesInBox("world", -5, 5, -5, 5).contains(id1));
        assertFalse(idx.getCandidatesInBox("world", -5, 5, -5, 5).contains(id2));
        assertEquals(1.0 / Math.pow(4, 1.25), UpgradeTree.overlapTileWeight(4), 1e-12);
        assertEquals(2.30, UpgradeTree.speedMultiplier(3), 1e-12);
    }

    @Test
    void testExtendedCropTypesAndAliases() {
        assertEquals(10, CropType.values().length);
        assertEquals(CropType.BAMBOO, CropType.fromString("bamboo").orElseThrow());
        assertEquals(CropType.SUGAR_CANE, CropType.fromString("sugarcane").orElseThrow());
        assertEquals(CropType.SUGAR_CANE, CropType.fromString("sugar_cane").orElseThrow());
        assertEquals(CropType.CACTUS, CropType.fromString("cactus").orElseThrow());
        assertEquals(CropType.MELON, CropType.fromString("melon").orElseThrow());
        assertEquals(CropType.PUMPKIN, CropType.fromString("pumpkin").orElseThrow());

        assertEquals(org.bukkit.Material.MELON_SLICE, CropType.MELON.getDropMaterial());
        assertEquals("Sugar cane", CropType.SUGAR_CANE.getDisplayName());
        assertTrue(CropType.WHEAT.isAgeableCrop());
        assertFalse(CropType.MELON.isAgeableCrop());
        assertFalse(CropType.BAMBOO.isAgeableCrop());
        assertTrue(CropType.BAMBOO.isBonemealable());
        assertFalse(CropType.CACTUS.isBonemealable());
        assertFalse(CropType.MELON.isBonemealable());
        assertFalse(CropType.PUMPKIN.isBonemealable());
        assertFalse(CropType.SUGAR_CANE.isBonemealable());
        assertEquals(org.bukkit.Material.HAY_BLOCK, dev.hex.coppergolems.storage.ChestManager.blockCompactorOutput(CropType.WHEAT).orElseThrow());
        assertEquals(org.bukkit.Material.BAMBOO_BLOCK, dev.hex.coppergolems.storage.ChestManager.blockCompactorOutput(CropType.BAMBOO).orElseThrow());
        assertTrue(dev.hex.coppergolems.storage.ChestManager.blockCompactorOutput(CropType.CARROT).isEmpty());

        // Vertical stalk base deduplication (Bamboo/Sugar Cane/Cactus count 1 per stalk, not per height block)
        assertTrue(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.BAMBOO, org.bukkit.Material.GRASS_BLOCK));
        assertFalse(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.BAMBOO, org.bukkit.Material.BAMBOO));
        assertFalse(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.BAMBOO, org.bukkit.Material.BAMBOO_SAPLING));
        assertTrue(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.SUGAR_CANE, org.bukkit.Material.SAND));
        assertFalse(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.SUGAR_CANE, org.bukkit.Material.SUGAR_CANE));
        assertTrue(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.CACTUS, org.bukkit.Material.SAND));
        assertFalse(dev.hex.coppergolems.spatial.PlotScanner.isValidVerticalBase(CropType.CACTUS, org.bukkit.Material.CACTUS));

        // Stem-to-fruit facing direction validation (1 stem -> 1 attached melon/pumpkin)
        assertTrue(dev.hex.coppergolems.spatial.PlotScanner.isStemFacingTarget(org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.SOUTH));
        assertFalse(dev.hex.coppergolems.spatial.PlotScanner.isStemFacingTarget(org.bukkit.block.BlockFace.NORTH, org.bukkit.block.BlockFace.EAST));
    }

    @Test
    void testPlaceholderExpansionResolution(@TempDir Path tempDir) throws Exception {
        GolemRepository repo = new GolemRepository(tempDir.resolve("papi.db").toFile());
        repo.init();
        try {
            ShardManager shards = new ShardManager(repo);
            GlobalBoostManager boost = new GlobalBoostManager();
            UUID owner = UUID.randomUUID();
            UUID other = UUID.randomUUID();
            shards.addShards(owner, 1250L);
            boost.activateBoost(2.5, 120_000L);

            GolemData h1 = new GolemData(UUID.randomUUID(), owner, "world", 0, 64, 0, CropType.MELON,
                    1, 0, 0, 2, 0, 0, 2, null, null, null, 10, 4.25, 1000L, 0.0, 35, null);
            GolemData h2 = new GolemData(UUID.randomUUID(), owner, "world", 20, 64, 0, CropType.SUGAR_CANE,
                    0, 0, 0, 0, 0, 0, 2, null, null, null, 8, 1.50, 1000L, 0.0, 15, null);
            GolemData sup = new GolemData(UUID.randomUUID(), owner, "world", 5, 64, 0, CropType.WHEAT,
                    1, 0, 0, 1, 0, 0, 2, null, null, null, 2, 0.0, 1000L, 0.0, 0, null);
            sup.setRole(GolemData.Role.SUPPORT);
            GolemData foreign = new GolemData(UUID.randomUUID(), other, "world", 100, 64, 0, CropType.CACTUS,
                    0, 0, 0, 0, 0, 0, 2, null, null, null, 4, 2.00, 1000L, 0.0, 0, null);

            List<GolemData> all = List.of(h1, h2, sup, foreign);

            assertEquals("1250", GolemPlaceholderExpansion.resolve(owner, "shards", all, shards, boost));
            assertEquals("1,250", GolemPlaceholderExpansion.resolve(owner, "shards_formatted", all, shards, boost));
            assertEquals("3", GolemPlaceholderExpansion.resolve(owner, "count", all, shards, boost));
            assertEquals("2", GolemPlaceholderExpansion.resolve(owner, "harvesters", all, shards, boost));
            assertEquals("1", GolemPlaceholderExpansion.resolve(owner, "support", all, shards, boost));
            assertEquals("5.75", GolemPlaceholderExpansion.resolve(owner, "total_rate", all, shards, boost));
            assertEquals("18", GolemPlaceholderExpansion.resolve(owner, "total_tiles", all, shards, boost));
            assertEquals("50", GolemPlaceholderExpansion.resolve(owner, "total_buffer", all, shards, boost));
            assertEquals("3", GolemPlaceholderExpansion.resolve(owner, "total_overclocks", all, shards, boost));
            assertEquals("1", GolemPlaceholderExpansion.resolve(owner, "crop_melon_count", all, shards, boost));
            assertEquals("4.25", GolemPlaceholderExpansion.resolve(owner, "crop_melon_rate", all, shards, boost));
            assertEquals("1", GolemPlaceholderExpansion.resolve(owner, "crop_sugarcane_count", all, shards, boost));
            assertEquals("4", GolemPlaceholderExpansion.resolve(owner, "server_count", all, shards, boost));
            assertEquals("7.75", GolemPlaceholderExpansion.resolve(owner, "server_rate", all, shards, boost));
            assertEquals("2.50x", GolemPlaceholderExpansion.resolve(null, "boost", all, shards, boost));
            assertEquals("true", GolemPlaceholderExpansion.resolve(null, "boost_active", all, shards, boost));
            assertNull(GolemPlaceholderExpansion.resolve(owner, "unknown_key", all, shards, boost));
        } finally {
            repo.close();
        }
    }
}
