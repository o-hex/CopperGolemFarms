package dev.hex.coppergolems;

import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.math.ProductionMath;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.spatial.SpatialIndex;
import dev.hex.coppergolems.storage.GolemRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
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
}
