package dev.hex.coppergolems.math;

/**
 * Bloons TD 6-style 3-path crosspathing rules + Overclocking past the cap.
 * Normal caps: 1 Main Path up to 5, 1 Crosspath up to 2, 3rd Path locked at 0 (max 5-2-0).
 * Overclocking: unlocked once a Golem is maxed (total base == 7), pushing bonus levels into ANY path.
 */
public final class UpgradeTree {
    public static final int MAIN_CAP = 5;
    public static final int CROSS_CAP = 2;
    public static final int MAX_BASE_TOTAL = MAIN_CAP + CROSS_CAP; // 7 (e.g. 5-2-0)

    private static final double[] OVERLAP_WEIGHT_CACHE = new double[65];
    private static final double[] SPEED_MULT_CACHE = new double[33];

    static {
        for (int n = 0; n < OVERLAP_WEIGHT_CACHE.length; n++) {
            OVERLAP_WEIGHT_CACHE[n] = n <= 1 ? 1.0 : 1.0 / Math.pow(n, 1.25);
        }
        for (int a = 0; a < SPEED_MULT_CACHE.length; a++) {
            double base = 1.0 + 0.45 * a;
            if (a > 2) {
                base += 0.65 * Math.pow(a - 2, 1.55);
            }
            SPEED_MULT_CACHE[a] = base;
        }
    }

    public enum Path {
        A, // Harvest Speed
        B, // Plot Mastery (Radius & Tile Yield)
        C  // Logistics (Buffer, Auto-Compactor, Super-Compactor, Overflow Shards)
    }

    private UpgradeTree() {}

    /**
     * Exact BTD6 normal upgrade eligibility check.
     */
    public static boolean canUpgradeNormal(int a, int b, int c, Path target) {
        int cur = levelOf(a, b, c, target);
        if (cur >= MAIN_CAP) {
            return false;
        }
        int next = cur + 1;

        // Rule 1: At most 2 paths can be > 0 (3rd path locked)
        int nonZeroOther = 0;
        if (target != Path.A && a > 0) nonZeroOther++;
        if (target != Path.B && b > 0) nonZeroOther++;
        if (target != Path.C && c > 0) nonZeroOther++;
        if (cur == 0 && nonZeroOther >= 2) {
            return false;
        }

        // Rule 2: At most 1 path can exceed CROSS_CAP (2)
        boolean anotherAboveCross = (target != Path.A && a > CROSS_CAP)
                || (target != Path.B && b > CROSS_CAP)
                || (target != Path.C && c > CROSS_CAP);
        if (next > CROSS_CAP && anotherAboveCross) {
            return false;
        }

        return true;
    }

    public static boolean isMaxedBase(int a, int b, int c) {
        return (a + b + c) >= MAX_BASE_TOTAL;
    }

    public static int levelOf(int a, int b, int c, Path path) {
        return switch (path) {
            case A -> a;
            case B -> b;
            case C -> c;
        };
    }

    /**
     * Bulk harvested crop cost for upgrading a path from currentLevel -> currentLevel + 1.
     */
    public static int cropCostForNextLevel(int currentLevel) {
        return switch (currentLevel + 1) {
            case 1 -> 256;     // 4 stacks
            case 2 -> 1024;    // 16 stacks
            case 3 -> 6400;    // 100 stacks
            case 4 -> 32000;   // 500 stacks
            case 5 -> 160000;  // 2,500 stacks
            default -> Integer.MAX_VALUE;
        };
    }

    /**
     * Shard breakthrough cost for T4 and T5 normal upgrades.
     */
    public static long shardCostForNextLevel(int currentLevel) {
        return switch (currentLevel + 1) {
            case 4 -> 35L;
            case 5 -> 100L;
            default -> 0L;
        };
    }

    /**
     * Exponential Shard cost for gambling an Overclock level.
     */
    public static long overclockShardCost(int totalOverclocks) {
        return Math.round(100.0 * Math.pow(2.2, Math.max(0, totalOverclocks)));
    }

    /**
     * Decreasing success probability for Overclock gambling (75% -> 54% -> 39% -> ... floor 8%).
     */
    public static double overclockSuccessChance(int totalOverclocks) {
        return Math.max(0.08, 0.75 * Math.pow(0.72, Math.max(0, totalOverclocks)));
    }

    /**
     * Path A (Harvest Speed) multiplier.
     */
    public static double speedMultiplier(int effA) {
        int clamped = Math.max(0, effA);
        if (clamped < SPEED_MULT_CACHE.length) {
            return SPEED_MULT_CACHE[clamped];
        }
        double base = 1.0 + 0.45 * clamped;
        if (clamped > 2) {
            base += 0.65 * Math.pow(clamped - 2, 1.55);
        }
        return base;
    }

    /**
     * Path B (Plot Mastery) work radius: 0->2 (5x5), 1->3 (7x7), 2->4 (9x9), 3->5 (11x11), 4+->6 (13x13).
     */
    public static int workRadius(int baseRadius, int effB) {
        return baseRadius + Math.min(4, Math.max(0, effB));
    }

    /**
     * Path B (Plot Mastery) tile yield multiplier.
     */
    public static double tileYieldMultiplier(int effB) {
        return 1.0 + 0.08 * Math.max(0, effB);
    }

    /**
     * Vertical range unlocked at Shard breakthroughs: T0-3 -> ±1 Y, T4 -> ±2 Y, T5+ -> ±3 Y.
     */
    public static int cropVerticalRange(int effB) {
        if (effB >= 5) return 3;
        if (effB >= 4) return 2;
        return 1;
    }

    /**
     * Path C (Logistics) horizontal Copper Chest range: 0->±2 (5x5), 1->±3 (7x7), ..., 5+->±7 (15x15).
     */
    public static int chestHorizontalRange(int effC) {
        return 2 + Math.min(5, Math.max(0, effC));
    }

    /**
     * Path C (Logistics) vertical Copper Chest range: T0-3 -> ±1 Y, T4 -> ±2 Y, T5+ -> ±4 Y.
     */
    public static int chestVerticalRange(int effC) {
        if (effC >= 5) return 4;
        if (effC >= 4) return 2;
        return 1;
    }

    /**
     * Path C (Logistics) internal buffer slot count (6 base + 3 per level, capped at 24).
     */
    public static int bufferSlots(int baseSlots, int effC) {
        return Math.min(24, Math.max(1, baseSlots) + Math.max(0, effC) * 3);
    }

    public record UpgradeInfo(String name, String description) {}

    public static String trackTitle(Path path) {
        return switch (path) {
            case A -> "Harvest Speed";
            case B -> "Plot Mastery";
            case C -> "Logistics";
        };
    }

    public static UpgradeInfo upgradeInfo(Path path, int tier) {
        return switch (path) {
            case A -> switch (tier) {
                case 1 -> new UpgradeInfo("Harvest Speed I", "Harvest speed: 1.35x");
                case 2 -> new UpgradeInfo("Harvest Speed II", "Harvest speed: 1.70x");
                case 3 -> new UpgradeInfo("Harvest Speed III", "Harvest speed: 2.30x");
                case 4 -> new UpgradeInfo("Harvest Speed IV", "Harvest speed: 3.11x");
                case 5 -> new UpgradeInfo("Harvest Speed V", "Harvest speed: 4.05x");
                default -> new UpgradeInfo("Overclock · Harvest Speed", "+35% speed + bonus scaling per OC");
            };
            case B -> switch (tier) {
                case 1 -> new UpgradeInfo("Plot Mastery I", "Range: 7x7 (±1 Y) · +12% tile yield");
                case 2 -> new UpgradeInfo("Plot Mastery II", "Range: 9x9 (±1 Y) · +24% tile yield");
                case 3 -> new UpgradeInfo("Plot Mastery III", "Range: 11x11 (±1 Y) · +36% tile yield");
                case 4 -> new UpgradeInfo("Plot Mastery IV", "Range: 13x13 (±2 Y) · +48% tile yield");
                case 5 -> new UpgradeInfo("Plot Mastery V", "Range: 13x13 (±4 Y) · +60% tile yield");
                default -> new UpgradeInfo("Overclock · Plot Mastery", "+12% tile yield per OC");
            };
            case C -> switch (tier) {
                case 1 -> new UpgradeInfo("Logistics I", "Buffer: 12 slots · Chests ±1 Y");
                case 2 -> new UpgradeInfo("Logistics II", "Buffer: 15 slots · Block Compactor (9x)");
                case 3 -> new UpgradeInfo("Logistics III", "Buffer: 18 slots · Super Compactor (160x)");
                case 4 -> new UpgradeInfo("Logistics IV", "Buffer: 21 slots · Chests ±2 Y");
                case 5 -> new UpgradeInfo("Logistics V", "Buffer: 24 slots · Chests ±4 Y · Overflow → Shards");
                default -> new UpgradeInfo("Overclock · Logistics", "+3 buffer slots per OC (max 24)");
            };
        };
    }

    public static double computeRatePerSec(int validTiles, double baseRatePerTile, int effA, int effB) {
        return computeRatePerSec(validTiles, baseRatePerTile, effA, effB, 1.0);
    }

    /**
     * Combined rate per second for a Harvester Golem with effective (overlap-adjusted) tiles and Support Aura boost.
     */
    public static double computeRatePerSec(double effectiveTiles, double baseRatePerTile, int effA, int effB, double supportMultiplier) {
        if (effectiveTiles <= 0.0 || baseRatePerTile <= 0.0) {
            return 0.0;
        }
        return effectiveTiles * baseRatePerTile * speedMultiplier(effA) * tileYieldMultiplier(effB) * Math.max(1.0, supportMultiplier);
    }

    /**
     * Per-tile yield weight when N Harvesters overlap on the same crop tile: 1 / N^1.25.
     */
    public static double overlapTileWeight(int harvesterCount) {
        if (harvesterCount <= 1) return 1.0;
        if (harvesterCount < OVERLAP_WEIGHT_CACHE.length) {
            return OVERLAP_WEIGHT_CACHE[harvesterCount];
        }
        return 1.0 / Math.pow(harvesterCount, 1.25);
    }

    /**
     * Support Golem Aura bonus (Path A): +20% base + 15% per level (e.g. 0->+20%, 5->+95%).
     */
    public static double supportAuraBonus(int effA) {
        return 0.20 + 0.15 * Math.max(0, effA);
    }

    /**
     * Stacks multiple Support Golem bonuses with diminishing returns (sorted descending: bonus_i * 0.85^i).
     */
    public static double combinedSupportMultiplier(java.util.List<Double> bonuses) {
        if (bonuses == null || bonuses.isEmpty()) return 1.0;
        java.util.List<Double> sorted = new java.util.ArrayList<>(bonuses);
        sorted.sort(java.util.Collections.reverseOrder());
        double totalBonus = 0.0;
        for (int i = 0; i < sorted.size(); i++) {
            totalBonus += sorted.get(i) * Math.pow(0.85, i);
        }
        return 1.0 + totalBonus;
    }
}
