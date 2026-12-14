package dev.hex.coppergolems.storage;

import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.math.ProductionMath;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.function.Consumer;

/**
 * Lazy O(1) catch-up + Active-Viewer live trickle for physical Copper Chests,
 * with Path C Logistics: dynamic buffer, Auto-Compactor I, Super-Compactor, and Overflow Shard Converter.
 */
public final class ChestManager {
    private static final int SUPER_COMPACT_RATIO = 160;
    private static final int OVERFLOW_ITEMS_PER_SHARD = 64;

    private final Plugin plugin;
    private final int baseBufferSlots;
    private final long trickleTicks;
    private final ShardManager shardManager;
    private final GlobalBoostManager globalBoostManager;
    private final Consumer<GolemData> persistCallback;
    private final NamespacedKey keyCondensedCrop;

    // chestKey -> Golem UUID
    private final Map<String, UUID> chestToGolem = new HashMap<>();
    // Currently open chests (Golem UUID -> viewer count)
    private final Map<UUID, Integer> activeViewedGolems = new HashMap<>();
    private final Map<UUID, GolemData> golemsById;

    private BukkitTask trickleTask;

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
    }

    public int getBufferMaxItems(GolemData golem) {
        return UpgradeTree.bufferSlots(baseBufferSlots, golem.getEffectiveC()) * 64;
    }

    public void start() {
        trickleTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (activeViewedGolems.isEmpty()) {
                return;
            }
            long now = System.currentTimeMillis();
            for (UUID golemId : new ArrayList<>(activeViewedGolems.keySet())) {
                GolemData golem = golemsById.get(golemId);
                if (golem != null) {
                    flushToChest(golem, now, false);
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
        activeViewedGolems.remove(golem.getId());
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

    public void onChestOpened(GolemData golem) {
        flushToChest(golem, System.currentTimeMillis(), true);
        activeViewedGolems.merge(golem.getId(), 1, Integer::sum);
    }

    public void onChestClosed(GolemData golem) {
        activeViewedGolems.computeIfPresent(golem.getId(), (k, v) -> v <= 1 ? null : v - 1);
        flushToChest(golem, System.currentTimeMillis(), true);
    }

    /**
     * O(1) lazy timestamp catch-up with Path C Auto-Compactor, Super-Compactor, and Overflow Shard Converter.
     */
    public int flushToChest(GolemData golem, long nowMillis, boolean persistNow) {
        long elapsed = globalBoostManager != null
                ? globalBoostManager.computeEffectiveElapsedMillis(golem.getLastFlushedMillis(), nowMillis)
                : Math.max(0L, nowMillis - golem.getLastFlushedMillis());
        ProductionMath.ProductionResult res = ProductionMath.computeProduced(
                elapsed, golem.getCachedRatePerSec(), golem.getFractionalRemainder()
        );

        golem.setLastFlushedMillis(nowMillis);
        golem.setFractionalRemainder(res.newRemainder());

        int totalRaw = res.wholeItems() + golem.getInternalBufferCount();
        if (totalRaw <= 0) {
            if (persistNow) persistCallback.accept(golem);
            return 0;
        }

        int effC = golem.getEffectiveC();
        int maxBuf = getBufferMaxItems(golem);
        int depositedRaw = 0;
        int remainingRaw = totalRaw;

        List<Inventory> chestInvs = resolveLinkedChestInventories(golem);
        for (Inventory chestInv : chestInvs) {
            if (remainingRaw <= 0) break;

            // Super-Compactor (Path C >= 3): 160 raw -> 1 Condensed Crop
            if (effC >= 3 && remainingRaw >= SUPER_COMPACT_RATIO) {
                int condensedCount = remainingRaw / SUPER_COMPACT_RATIO;
                int added = addStacks(chestInv, createCondensedCrop(golem.getCropType()), condensedCount);
                depositedRaw += added * SUPER_COMPACT_RATIO;
                remainingRaw -= added * SUPER_COMPACT_RATIO;
            }

            // Auto-Compactor I (Path C >= 2): 9 Wheat -> 1 Hay Bale
            if (effC >= 2 && golem.getCropType() == CropType.WHEAT && remainingRaw >= 9) {
                int bales = remainingRaw / 9;
                int added = addStacks(chestInv, new ItemStack(Material.HAY_BLOCK), bales);
                depositedRaw += added * 9;
                remainingRaw -= added * 9;
            }

            // Deposit remaining raw items into chest
            if (remainingRaw > 0) {
                int added = addStacks(chestInv, new ItemStack(golem.getCropType().getDropMaterial()), remainingRaw);
                depositedRaw += added;
                remainingRaw -= added;
            }
        }

        // Spill remainder into internal buffer without ever truncating existing items if maxBuf shrank from OC drop
        int currentBuf = golem.getInternalBufferCount();
        int effectiveCap = Math.max(maxBuf, currentBuf);
        if (remainingRaw > effectiveCap) {
            int overflow = remainingRaw - effectiveCap;
            if (effC >= 5 && shardManager != null) {
                long earnedShards = overflow / OVERFLOW_ITEMS_PER_SHARD;
                if (earnedShards > 0) {
                    shardManager.addShards(golem.getOwnerUuid(), earnedShards);
                }
            }
            golem.setInternalBufferCount(effectiveCap);
        } else {
            golem.setInternalBufferCount(remainingRaw);
        }

        if (persistNow) {
            persistCallback.accept(golem);
        }
        return depositedRaw;
    }

    private static int addStacks(Inventory inv, ItemStack template, int count) {
        int maxStack = template.getMaxStackSize();
        int remaining = count;
        int deposited = 0;
        while (remaining > 0) {
            int batch = Math.min(remaining, maxStack);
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

    public ItemStack createCondensedCrop(CropType crop) {
        String raw = crop.name().replace('_', ' ').toLowerCase();
        String nice = Character.toUpperCase(raw.charAt(0)) + raw.substring(1);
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
            for (ItemStack item : chestInv.getStorageContents()) {
                if (item == null || item.getType().isAir()) {
                    return false;
                }
                if (item.getType() == drop && item.getAmount() < maxStack) {
                    return false;
                }
            }
        }
        return true;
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
        Set<Inventory> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (GolemData.ChestPos pos : golem.getLinkedChests()) {
            Block block = world.getBlockAt(pos.x(), pos.y(), pos.z());
            if (block.getState() instanceof Container container) {
                Inventory inv = container.getInventory();
                if (seen.add(inv)) {
                    result.add(inv);
                }
            }
        }
        return result;
    }
}
