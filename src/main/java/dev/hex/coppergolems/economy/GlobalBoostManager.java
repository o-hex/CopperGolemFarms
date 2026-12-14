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
        if (multiplier <= 1.0 || durationMillis <= 0L) return;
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
     */
    public synchronized long computeEffectiveElapsedMillis(long fromMillis, long toMillis) {
        if (toMillis <= fromMillis) return 0L;
        long baseElapsed = toMillis - fromMillis;
        double bonusMillis = 0.0;
        for (BoostWindow w : windows) {
            long overlapStart = Math.max(fromMillis, w.startMillis);
            long overlapEnd = Math.min(toMillis, w.endMillis);
            if (overlapEnd > overlapStart) {
                bonusMillis += (overlapEnd - overlapStart) * (w.multiplier - 1.0);
            }
        }
        return baseElapsed + Math.round(bonusMillis);
    }
}
