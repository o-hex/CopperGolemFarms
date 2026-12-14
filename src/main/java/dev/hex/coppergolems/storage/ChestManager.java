package dev.hex.coppergolems.storage;

import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.math.ProductionMath;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.util.SchedulerCompat;
import dev.hex.coppergolems.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Lazy O(1) catch-up + Active-Viewer live trickle for physical Copper Chests,
 * with Path C Logistics: dynamic buffer, Auto-Compactor I, Super-Compactor, and Overflow Shard Converter.
 */
public final class ChestManager {
    private static final int SUPER_COMPACT_RATIO = 160;
    private static final int OVERFLOW_ITEMS_PER_SHARD = 64;

    private final Plugin plugin;
    private volatile int baseBufferSlots;
    private volatile long trickleTicks;
    private final ShardManager shardManager;
    private final GlobalBoostManager globalBoostManager;
    private final Consumer<GolemData> persistCallback;
    private final NamespacedKey keyCondensedCrop;

    // chestKey -> Golem UUID
    private final Map<String, UUID> chestToGolem = new ConcurrentHashMap<>();
    // Currently open chests (Golem UUID -> viewing player UUIDs, and Player UUID -> Golem UUID)
    private final Map<UUID, Set<UUID>> activeViewedGolems = new ConcurrentHashMap<>();
    private final Map<UUID, UUID> playerToViewedGolem = new ConcurrentHashMap<>();
    private final Map<UUID, GolemData> golemsById;
    private final EnumMap<CropType, ItemStack> condensedTemplates = new EnumMap<>(CropType.class);
    private final EnumMap<CropType, ItemStack> rawTemplates = new EnumMap<>(CropType.class);
    private final EnumMap<CropType, ItemStack> blockCompactorTemplates = new EnumMap<>(CropType.class);

    private SchedulerCompat.TaskHandle trickleTask;

    public ChestManager(
            Plugin plugin,
            Map<UUID, GolemData> golemsById,
            int baseBufferSlots,
            long trickleTicks,
            ShardManager shardManager,
            GlobalBoostManager globalBoostManager,
            Consumer<GolemData> persistCallback
    ) {
        this.plugin = plugin;
        this.golemsById = golemsById;
        this.baseBufferSlots = Math.max(1, baseBufferSlots);
        this.trickleTicks = Math.max(5L, trickleTicks);
        this.shardManager = shardManager;
        this.globalBoostManager = globalBoostManager;
        this.persistCallback = persistCallback;
        this.keyCondensedCrop = new NamespacedKey(plugin, "condensed_crop");
        for (CropType crop : CropType.values()) {
            this.rawTemplates.put(crop, new ItemStack(crop.getDropMaterial()));
            this.condensedTemplates.put(crop, buildCondensedCrop(crop));
        }
        this.blockCompactorTemplates.put(CropType.WHEAT, new ItemStack(Material.HAY_BLOCK));
        this.blockCompactorTemplates.put(CropType.BAMBOO, new ItemStack(Material.BAMBOO_BLOCK));
    }

    public void updateSettings(int baseBufferSlots, long trickleTicks) {
        this.baseBufferSlots = Math.max(1, baseBufferSlots);
        long nextTicks = Math.max(5L, trickleTicks);
        if (nextTicks != this.trickleTicks) {
            this.trickleTicks = nextTicks;
            if (trickleTask != null) {
                trickleTask.cancel();
                startTrickleLoop();
            }
        }
    }

    public int getBufferMaxItems(GolemData golem) {
        return UpgradeTree.bufferSlots(baseBufferSlots, golem.getEffectiveC()) * 64;
    }

    public void start() {
        startTrickleLoop();
    }

    private void startTrickleLoop() {
        trickleTask = SchedulerCompat.runGlobalTimer(plugin, () -> {
            if (activeViewedGolems.isEmpty()) {
                return;
            }
            for (UUID golemId : activeViewedGolems.keySet()) {
                GolemData golem = golemsById.get(golemId);
                if (golem == null) {
                    activeViewedGolems.remove(golemId);
                    continue;
                }
                World world = Bukkit.getWorld(golem.getWorldName());
                if (world == null) continue;
                if (SchedulerCompat.isFolia()) {
                    SchedulerCompat.runAtRegion(
                            plugin,
                            world,
                            golem.getX() >> 4,
                            golem.getZ() >> 4,
                            () -> flushToChest(golem, System.currentTimeMillis(), false)
                    );
                } else {
                    flushToChest(golem, System.currentTimeMillis(), false);
                }
            }
        }, trickleTicks, trickleTicks);
    }

    public void stop() {
        if (trickleTask != null) {
            trickleTask.cancel();
            trickleTask = null;
        }
        activeViewedGolems.clear();
        playerToViewedGolem.clear();
    }

    public void registerChestLink(GolemData golem) {
        for (GolemData.ChestPos pos : golem.getLinkedChests()) {
            chestToGolem.put(pos.key(golem.getWorldName()), golem.getId());
        }
    }

    public void unregisterChestLink(GolemData golem) {
        for (GolemData.ChestPos pos : golem.getLinkedChests()) {
            chestToGolem.remove(pos.key(golem.getWorldName()), golem.getId());
        }
        Set<UUID> viewers = activeViewedGolems.remove(golem.getId());
        if (viewers != null) {
            for (UUID playerId : viewers) {
                playerToViewedGolem.remove(playerId, golem.getId());
            }
        }
    }

    public void unregisterSingleChest(GolemData golem, Block block) {
        String key = block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
        chestToGolem.remove(key, golem.getId());
        golem.removeLinkedChest(block.getX(), block.getY(), block.getZ());
    }

    public Optional<GolemData> getGolemForChest(Block block) {
        String key = block.getWorld().getName() + ":" + block.getX() + ":" + block.getY() + ":" + block.getZ();
        UUID id = chestToGolem.get(key);
        return id != null ? Optional.ofNullable(golemsById.get(id)) : Optional.empty();
    }

    public boolean isLinkedChest(Block block) {
        return getGolemForChest(block).isPresent();
    }

    public void onChestOpened(UUID playerId, GolemData golem) {
        onChestClosed(playerId);
        flushToChest(golem, System.currentTimeMillis(), true);
        activeViewedGolems.computeIfAbsent(golem.getId(), k -> ConcurrentHashMap.newKeySet()).add(playerId);
        playerToViewedGolem.put(playerId, golem.getId());
    }

    public void onChestClosed(UUID playerId) {
        UUID golemId = playerToViewedGolem.remove(playerId);
        if (golemId == null) return;
        activeViewedGolems.computeIfPresent(golemId, (k, set) -> {
            set.remove(playerId);
            return set.isEmpty() ? null : set;
        });
        GolemData golem = golemsById.get(golemId);
        if (golem != null) {
            World world = Bukkit.getWorld(golem.getWorldName());
            if (world != null) {
                if (SchedulerCompat.isOwnedByCurrentRegion(world, golem.getX() >> 4, golem.getZ() >> 4)) {
                    flushToChest(golem, System.currentTimeMillis(), true);
                } else {
                    SchedulerCompat.runAtRegion(
                            plugin,
                            world,
                            golem.getX() >> 4,
                            golem.getZ() >> 4,
                            () -> flushToChest(golem, System.currentTimeMillis(), true)
                    );
                }
            }
        }
    }

    /**
     * O(1) lazy timestamp catch-up with Path C Auto-Compactor, Super-Compactor, and Overflow Shard Converter.
     */
    public int flushToChest(GolemData golem, long nowMillis, boolean persistNow) {
        if (golem.isSupport()) {
            return 0;
        }
        synchronized (golem) {
            if (golem.getLastFlushedMillis() <= 0L) {
                golem.setLastFlushedMillis(nowMillis);
                if (persistNow) persistCallback.accept(golem);
                return 0;
            }
            if (golem.getLastFlushedMillis() == nowMillis && golem.getInternalBufferCount() == 0) {
                if (persistNow) persistCallback.accept(golem);
                return 0;
            }
            long elapsed = globalBoostManager != null
                    ? globalBoostManager.computeEffectiveElapsedMillis(golem.getLastFlushedMillis(), nowMillis)
                    : Math.max(0L, nowMillis - golem.getLastFlushedMillis());
            ProductionMath.ProductionResult res = ProductionMath.computeProduced(
                    elapsed, golem.getCachedRatePerSec(), golem.getFractionalRemainder()
            );

            golem.setLastFlushedMillis(nowMillis);
            golem.setFractionalRemainder(res.newRemainder());

            long totalRaw = res.wholeItems() + golem.getInternalBufferCount();
            if (totalRaw <= 0) {
                if (persistNow) persistCallback.accept(golem);
                return 0;
            }

            int effC = golem.getEffectiveC();
            int maxBuf = getBufferMaxItems(golem);
            long depositedRaw = 0;
            long remainingRaw = totalRaw;

            List<Inventory> chestInvs = resolveLinkedChestInventories(golem);
            for (Inventory chestInv : chestInvs) {
                if (remainingRaw <= 0) break;

                // Super-Compactor (Path C >= 3): 160 raw -> 1 Condensed Crop
                if (effC >= 3 && remainingRaw >= SUPER_COMPACT_RATIO) {
                    long condensedCount = remainingRaw / SUPER_COMPACT_RATIO;
                    long added = addStacks(chestInv, condensedTemplates.get(golem.getCropType()), condensedCount);
                    depositedRaw += added * SUPER_COMPACT_RATIO;
                    remainingRaw -= added * SUPER_COMPACT_RATIO;
                }

                // Auto-Compactor I (Path C >= 2): 9x block compaction (Wheat -> Hay Bale, Bamboo -> Block of Bamboo)
                ItemStack blockCompacted = blockCompactorTemplates.get(golem.getCropType());
                if (effC >= 2 && blockCompacted != null && remainingRaw >= 9) {
                    long blocks = remainingRaw / 9;
                    long added = addStacks(chestInv, blockCompacted, blocks);
                    depositedRaw += added * 9;
                    remainingRaw -= added * 9;
                }

                // Deposit remaining raw items into chest
                if (remainingRaw > 0) {
                    long added = addStacks(chestInv, rawTemplates.get(golem.getCropType()), remainingRaw);
                    depositedRaw += added;
                    remainingRaw -= added;
                }
            }

            // Spill remainder into internal buffer without ever truncating existing items if maxBuf shrank from OC drop
            int currentBuf = golem.getInternalBufferCount();
            int effectiveCap = Math.max(maxBuf, currentBuf);
            if (remainingRaw > effectiveCap) {
                long overflow = remainingRaw - effectiveCap;
                if (effC >= 5 && shardManager != null) {
                    long totalOverflow = overflow + golem.getOverflowAccumulator();
                    long earnedShards = totalOverflow / OVERFLOW_ITEMS_PER_SHARD;
                    golem.setOverflowAccumulator((int) (totalOverflow % OVERFLOW_ITEMS_PER_SHARD));
                    if (earnedShards > 0) {
                        shardManager.addShards(golem.getOwnerUuid(), earnedShards);
                    }
                }
                golem.setInternalBufferCount(effectiveCap);
            } else {
                golem.setInternalBufferCount((int) remainingRaw);
            }

            if (persistNow) {
                persistCallback.accept(golem);
            }
            return (int) Math.min(Integer.MAX_VALUE, depositedRaw);
        }
    }

    private static long addStacks(Inventory inv, ItemStack template, long count) {
        int maxStack = template.getMaxStackSize();
        long remaining = count;
        long deposited = 0;
        while (remaining > 0) {
            int batch = (int) Math.min(remaining, maxStack);
            ItemStack stack = template.clone();
            stack.setAmount(batch);
            Map<Integer, ItemStack> leftover = inv.addItem(stack);
            if (leftover.isEmpty()) {
                deposited += batch;
                remaining -= batch;
            } else {
                int notAdded = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
                deposited += (batch - notAdded);
                break;
            }
        }
        return deposited;
    }

    public boolean isCondensedCrop(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(keyCondensedCrop, PersistentDataType.STRING);
    }

    public static Optional<Material> blockCompactorOutput(CropType crop) {
        return switch (crop) {
            case WHEAT -> Optional.of(Material.HAY_BLOCK);
            case BAMBOO -> Optional.of(Material.BAMBOO_BLOCK);
            default -> Optional.empty();
        };
    }

    public ItemStack createCondensedCrop(CropType crop) {
        return condensedTemplates.get(crop).clone();
    }

    private ItemStack buildCondensedCrop(CropType crop) {
        String nice = TextUtil.formatCropName(crop);
        ItemStack stack = new ItemStack(crop.getDropMaterial());
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(Component.text("Condensed " + nice, TextColor.fromHexString("#F6C177"))
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("160x " + nice, TextColor.fromHexString("#A89F96"))
                        .decoration(TextDecoration.ITALIC, false)
        ));
        meta.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        meta.getPersistentDataContainer().set(keyCondensedCrop, PersistentDataType.STRING, crop.name());
        stack.setItemMeta(meta);
        return stack;
    }

    public boolean isChestFull(GolemData golem) {
        List<Inventory> invs = resolveLinkedChestInventories(golem);
        if (invs.isEmpty()) return true;
        Material drop = golem.getCropType().getDropMaterial();
        int maxStack = drop.getMaxStackSize();
        for (Inventory chestInv : invs) {
            if (hasSpaceForRawDrop(chestInv, drop, maxStack)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasSpaceForRawDrop(Inventory chestInv, Material drop, int maxStack) {
        for (ItemStack item : chestInv.getStorageContents()) {
            if (item == null || item.getType().isAir()) {
                return true;
            }
            if (item.getType() == drop && !item.hasItemMeta() && item.getAmount() < maxStack) {
                return true;
            }
        }
        return false;
    }

    public Optional<Location> findFirstAvailableChestCenter(GolemData golem) {
        if (!golem.hasLinkedChest()) return Optional.empty();
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return Optional.empty();
        Material drop = golem.getCropType().getDropMaterial();
        int maxStack = drop.getMaxStackSize();
        for (GolemData.ChestPos pos : golem.getLinkedChests()) {
            if (!SchedulerCompat.isOwnedByCurrentRegion(world, pos.x() >> 4, pos.z() >> 4)) {
                continue;
            }
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (block.getState(false) instanceof Container container
                    && hasSpaceForRawDrop(container.getInventory(), drop, maxStack)) {
                return Optional.of(new Location(world, pos.x() + 0.5, pos.y() + 0.6, pos.z() + 0.5));
            }
        }
        return Optional.empty();
    }

    public boolean isStorageFull(GolemData golem) {
        // Path C >= 5 never stalls because overflow converts into Shards
        if (golem.getEffectiveC() >= 5) {
            return false;
        }
        boolean chestFull = !golem.hasLinkedChest() || isChestFull(golem);
        return chestFull && golem.getInternalBufferCount() >= getBufferMaxItems(golem);
    }

    private List<Inventory> resolveLinkedChestInventories(GolemData golem) {
        if (!golem.hasLinkedChest()) return Collections.emptyList();
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return Collections.emptyList();
        List<Inventory> result = new ArrayList<>();
        Set<String> seenKeys = new HashSet<>();
        for (GolemData.ChestPos pos : golem.getLinkedChests()) {
            if (!SchedulerCompat.isOwnedByCurrentRegion(world, pos.x() >> 4, pos.z() >> 4)) {
                continue;
            }
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (block.getState(false) instanceof Container container) {
                Inventory inv = container.getInventory();
                String invKey = canonicalInventoryKey(world.getName(), pos, inv);
                if (seenKeys.add(invKey)) {
                    result.add(inv);
                }
            }
        }
        return result;
    }

    private static String canonicalInventoryKey(String worldName, GolemData.ChestPos fallbackPos, Inventory inv) {
        if (inv.getHolder() instanceof DoubleChest dc
                && dc.getLeftSide() instanceof Chest left
                && dc.getRightSide() instanceof Chest right) {
            Block lb = left.getBlock();
            Block rb = right.getBlock();
            return "DC:" + worldName + ":" + lb.getX() + "," + lb.getY() + "," + lb.getZ()
                    + "|" + rb.getX() + "," + rb.getY() + "," + rb.getZ();
        }
        return fallbackPos.key(worldName);
    }
}
