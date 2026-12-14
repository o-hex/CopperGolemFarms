package dev.hex.coppergolems.math;

public final class ProductionMath {

    private ProductionMath() {}

    public record ProductionResult(long wholeItems, double newRemainder) {}

    /**
     * Tier multiplier: Tier 1 = 1.0x, each additional tier adds +35%.
     */
    public static double tierMultiplier(int tier) {
        int clamped = Math.max(1, tier);
        return 1.0 + (clamped - 1) * 0.35;
    }

    /**
     * Effective items/sec for a Golem given valid plot tiles, crop base rate, and tier.
     */
    public static double computeRatePerSec(int validTiles, double baseRatePerTile, int tier) {
        if (validTiles <= 0 || baseRatePerTile <= 0.0) {
            return 0.0;
        }
        return validTiles * baseRatePerTile * tierMultiplier(tier);
    }

    /**
     * O(1) lazy timestamp production calculation.
     */
    public static ProductionResult computeProduced(long elapsedMillis, double ratePerSec, double existingRemainder) {
        if (elapsedMillis <= 0 || ratePerSec <= 0.0 || !Double.isFinite(ratePerSec)) {
            return new ProductionResult(0L, Math.max(0.0, Double.isFinite(existingRemainder) ? existingRemainder : 0.0));
        }
        double rem = Math.max(0.0, Double.isFinite(existingRemainder) ? existingRemainder : 0.0);
        double total = rem + (elapsedMillis / 1000.0) * ratePerSec;
        long whole = (long) Math.floor(total);
        double remainder = total - whole;
        return new ProductionResult(whole, remainder);
    }
}
