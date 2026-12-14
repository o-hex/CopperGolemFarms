package dev.hex.coppergolems;

import dev.hex.coppergolems.math.ProductionMath;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.spatial.SpatialIndex;
import org.junit.jupiter.api.Test;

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
}
