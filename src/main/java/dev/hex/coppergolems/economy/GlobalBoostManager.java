package dev.hex.coppergolems.economy;

import java.util.ArrayList;
import java.util.List;

/**
 * Zero-lag Server-Wide Boost timeline.
 * Computes exact effective elapsed milliseconds over any [fromMillis, toMillis] interval
 * in O(active_windows), so even offline/unloaded Golems receive exact global boost credit.
 */
public final class GlobalBoostManager {
    public record BoostWindow(long startMillis, long endMillis, double multiplier) {}

    private final List<BoostWindow> windows = new ArrayList<>();

    public synchronized void activateBoost(double multiplier, long durationMillis) {
        if (!Double.isFinite(multiplier) || multiplier <= 1.0 || durationMillis <= 0L) return;
        long now = System.currentTimeMillis();
        windows.add(new BoostWindow(now, now + durationMillis, multiplier));
        // Keep history bounded (drop windows older than 7 days)
        long cutoff = now - (7L * 24L * 3600L * 1000L);
        windows.removeIf(w -> w.endMillis < cutoff);
    }

    public synchronized double getCurrentMultiplier() {
        long now = System.currentTimeMillis();
        double mult = 1.0;
        for (BoostWindow w : windows) {
            if (now >= w.startMillis && now < w.endMillis) {
                mult = Math.max(mult, w.multiplier);
            }
        }
        return mult;
    }

    public synchronized long getRemainingMillis() {
        long now = System.currentTimeMillis();
        long maxEnd = 0L;
        for (BoostWindow w : windows) {
            if (now >= w.startMillis && now < w.endMillis && w.endMillis > maxEnd) {
                maxEnd = w.endMillis;
            }
        }
        return maxEnd > now ? (maxEnd - now) : 0L;
    }

    /**
     * Integrates effective elapsed milliseconds between [fromMillis, toMillis] taking all boost windows into account.
     * Uses the maximum active boost multiplier on any overlapping sub-interval, matching getCurrentMultiplier().
     */
    public synchronized long computeEffectiveElapsedMillis(long fromMillis, long toMillis) {
        if (toMillis <= fromMillis) return 0L;
        long baseElapsed = toMillis - fromMillis;
        if (windows.isEmpty()) {
            return baseElapsed;
        }

        // Collect sorted unique boundary timestamps within [fromMillis, toMillis]
        java.util.TreeSet<Long> points = new java.util.TreeSet<>();
        points.add(fromMillis);
        points.add(toMillis);
        for (BoostWindow w : windows) {
            if (w.endMillis > fromMillis && w.startMillis < toMillis) {
                points.add(Math.max(fromMillis, w.startMillis));
                points.add(Math.min(toMillis, w.endMillis));
            }
        }

        double bonusMillis = 0.0;
        Long prev = null;
        for (Long cur : points) {
            if (prev != null && cur > prev) {
                double maxMult = 1.0;
                for (BoostWindow w : windows) {
                    if (w.startMillis <= prev && w.endMillis >= cur) {
                        maxMult = Math.max(maxMult, w.multiplier);
                    }
                }
                if (maxMult > 1.0) {
                    bonusMillis += (cur - prev) * (maxMult - 1.0);
                }
            }
            prev = cur;
        }
        return baseElapsed + Math.round(bonusMillis);
    }
}
