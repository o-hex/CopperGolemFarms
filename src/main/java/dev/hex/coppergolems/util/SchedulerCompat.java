package dev.hex.coppergolems.util;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Dual Bukkit/Paper + Folia/Canvas scheduler and region compatibility bridge.
 * Uses standard BukkitScheduler on Bukkit/Paper and ThreadedRegions schedulers on Folia/Canvas.
 */
public final class SchedulerCompat {
    public interface TaskHandle {
        void cancel();
    }

    private static final boolean IS_FOLIA = detectFolia();

    private SchedulerCompat() {}

    private static boolean detectFolia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer");
            return true;
        } catch (ClassNotFoundException e) {
            return false;
        }
    }

    public static boolean isFolia() {
        return IS_FOLIA;
    }

    public static boolean isOwnedByCurrentRegion(World world, int chunkX, int chunkZ) {
        return !IS_FOLIA || FoliaBridge.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    public static boolean isOwnedByCurrentRegion(Entity entity) {
        return !IS_FOLIA || FoliaBridge.isOwnedByCurrentRegion(entity);
    }

    public static void runGlobal(Plugin plugin, Runnable task) {
        if (IS_FOLIA) {
            FoliaBridge.runGlobal(plugin, task);
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    public static TaskHandle runGlobalTimer(Plugin plugin, Runnable task, long delayTicks, long periodTicks) {
        long delay = Math.max(1L, delayTicks);
        long period = Math.max(1L, periodTicks);
        if (IS_FOLIA) {
            return FoliaBridge.runGlobalTimer(plugin, task, delay, period);
        }
        BukkitTask bt = Bukkit.getScheduler().runTaskTimer(plugin, task, delay, period);
        return bt::cancel;
    }

    public static void runAtRegion(Plugin plugin, World world, int chunkX, int chunkZ, Runnable task) {
        if (IS_FOLIA) {
            FoliaBridge.runAtRegion(plugin, world, chunkX, chunkZ, task);
        } else {
            Bukkit.getScheduler().runTask(plugin, task);
        }
    }

    public static TaskHandle runAtRegionDelayed(Plugin plugin, World world, int chunkX, int chunkZ, Runnable task, long delayTicks) {
        long delay = Math.max(1L, delayTicks);
        if (IS_FOLIA) {
            return FoliaBridge.runAtRegionDelayed(plugin, world, chunkX, chunkZ, task, delay);
        }
        BukkitTask bt = Bukkit.getScheduler().runTaskLater(plugin, task, delay);
        return bt::cancel;
    }

    public static void runAtEntity(Plugin plugin, Entity entity, Runnable task, Runnable retired) {
        if (IS_FOLIA) {
            FoliaBridge.runAtEntity(plugin, entity, task, retired);
        } else {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (entity.isValid() && !entity.isDead()) {
                    task.run();
                } else if (retired != null) {
                    retired.run();
                }
            });
        }
    }

    public static TaskHandle runAtEntityDelayed(Plugin plugin, Entity entity, Runnable task, Runnable retired, long delayTicks) {
        long delay = Math.max(1L, delayTicks);
        if (IS_FOLIA) {
            return FoliaBridge.runAtEntityDelayed(plugin, entity, task, retired, delay);
        }
        BukkitTask bt = Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (entity.isValid() && !entity.isDead()) {
                task.run();
            } else if (retired != null) {
                retired.run();
            }
        }, delay);
        return bt::cancel;
    }

    public static void teleportEntity(Entity entity, Location target) {
        if (IS_FOLIA) {
            FoliaBridge.teleportAsync(entity, target);
        } else {
            entity.teleport(target);
        }
    }

    private static final class FoliaBridge {
        private static boolean isOwnedByCurrentRegion(World world, int chunkX, int chunkZ) {
            return Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
        }

        private static boolean isOwnedByCurrentRegion(Entity entity) {
            return Bukkit.isOwnedByCurrentRegion(entity);
        }

        private static void runGlobal(Plugin plugin, Runnable task) {
            Bukkit.getGlobalRegionScheduler().execute(plugin, task);
        }

        private static TaskHandle runGlobalTimer(Plugin plugin, Runnable task, long delay, long period) {
            ScheduledTask st = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, ignored -> task.run(), delay, period);
            return st::cancel;
        }

        private static void runAtRegion(Plugin plugin, World world, int chunkX, int chunkZ, Runnable task) {
            Bukkit.getRegionScheduler().execute(plugin, world, chunkX, chunkZ, task);
        }

        private static TaskHandle runAtRegionDelayed(Plugin plugin, World world, int chunkX, int chunkZ, Runnable task, long delay) {
            ScheduledTask st = Bukkit.getRegionScheduler().runDelayed(plugin, world, chunkX, chunkZ, ignored -> task.run(), delay);
            return st::cancel;
        }

        private static void runAtEntity(Plugin plugin, Entity entity, Runnable task, Runnable retired) {
            entity.getScheduler().run(plugin, ignored -> task.run(), retired);
        }

        private static TaskHandle runAtEntityDelayed(Plugin plugin, Entity entity, Runnable task, Runnable retired, long delay) {
            ScheduledTask st = entity.getScheduler().runDelayed(plugin, ignored -> task.run(), retired, delay);
            return st != null ? st::cancel : () -> {};
        }

        private static void teleportAsync(Entity entity, Location target) {
            entity.teleportAsync(target);
        }
    }
}
