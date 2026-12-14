package dev.hex.coppergolems.listener;

import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.gui.GolemGui;
import dev.hex.coppergolems.item.CustomSeedManager;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.spatial.PlotScanner;
import dev.hex.coppergolems.storage.ChestManager;
import dev.hex.coppergolems.util.MessageManager;
import dev.hex.coppergolems.util.TextUtil;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Directional;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFadeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockGrowEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockShearEntityEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerLeashEntityEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractAtEntityEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import java.util.Locale;
import java.util.Map;
import java.util.Optional;

public final class GolemListener implements Listener {
    private final GolemManager golemManager;
    private final ChestManager chestManager;
    private final CustomSeedManager seedManager;
    private final GolemGui golemGui;
    private final MessageManager messages;

    public GolemListener(GolemManager golemManager, ChestManager chestManager, CustomSeedManager seedManager, GolemGui golemGui, MessageManager messages) {
        this.golemManager = golemManager;
        this.chestManager = chestManager;
        this.seedManager = seedManager;
        this.golemGui = golemGui;
        this.messages = messages;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPreventSeedPlanting(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (seedManager.isCustomSeed(item)) {
            event.setCancelled(true);
            messages.sendActionBar(event.getPlayer(), "seeds.cannot-plant", Map.of());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlaceGolem(PlayerInteractEvent event) {
        EquipmentSlot hand = event.getHand();
        if ((hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND)
                || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        ItemStack item = event.getItem();
        if (!golemManager.isGolemItem(item) || event.getClickedBlock() == null) {
            return;
        }
        event.setCancelled(true);
        Block target = event.getClickedBlock().getRelative(event.getBlockFace());
        if (!target.isPassable() || golemManager.hasGolemAt(target.getLocation())) {
            return;
        }
        GolemData placed = golemManager.placeGolem(event.getPlayer(), target.getLocation(), item);
        if (event.getPlayer().getGameMode() != org.bukkit.GameMode.CREATIVE) {
            ItemStack handItem = event.getPlayer().getInventory().getItem(hand);
            if (handItem != null && handItem.getAmount() > 0) {
                handItem.setAmount(handItem.getAmount() - 1);
                event.getPlayer().getInventory().setItem(hand, handItem.getAmount() > 0 ? handItem : null);
            }
        }
        messages.send(event.getPlayer(), "golem.placed", Map.of(
                "crop", TextUtil.formatCropName(placed.getCropType()),
                "paths", placed.getPathLabel(),
                "tiles", String.valueOf(placed.getValidTiles()),
                "rate", String.format(Locale.ROOT, "%.2f", placed.getCachedRatePerSec()),
                "chest", placed.hasLinkedChest() ? "Yes" : "No"
        ));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockPlaceCancelGolem(BlockPlaceEvent event) {
        if (golemManager.isGolemItem(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractGolemEntity(PlayerInteractEntityEvent event) {
        Optional<GolemData> opt = golemManager.getGolemByEntity(event.getRightClicked());
        if (opt.isEmpty()) return;
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) return;

        Player player = event.getPlayer();
        GolemData golem = opt.get();

        if (player.isSneaking()) {
            if (golemGui.isLockedByOther(player, golem)) {
                messages.send(player, "golem.busy");
                return;
            }
            golemManager.pickupGolem(player, golem);
            messages.send(player, "golem.picked-up");
            return;
        }

        // Revalidate plot & flush, then open Golem Management GUI
        golemManager.revalidateIfStale(golem);
        golemGui.open(player, golem);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteractGolemAt(PlayerInteractAtEntityEvent event) {
        if (golemManager.isGolemEntity(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGuiClick(InventoryClickEvent event) {
        if (!(event.getInventory().getHolder() instanceof GolemGui.Holder holder)) {
            return;
        }
        event.setCancelled(true);
        if (event.getWhoClicked() instanceof Player player && event.getClickedInventory() == event.getView().getTopInventory()) {
            golemGui.handleClick(player, holder, event.getSlot(), event.getView().getTopInventory(), event.isShiftClick());
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGuiDrag(InventoryDragEvent event) {
        if (event.getInventory().getHolder() instanceof GolemGui.Holder) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        // Flush linked chest before breaking so all earned items drop naturally, then unlink only this chest
        chestManager.getGolemForChest(block).ifPresent(golem -> {
            chestManager.flushToChest(golem, System.currentTimeMillis(), false);
            chestManager.unregisterSingleChest(golem, block);
            golemManager.persist(golem);
        });
        // Roll rare Prime Seed drop on manual player break of a mature/valid crop
        CustomSeedManager.cropFromBlockMaterial(block.getType()).ifPresent(crop -> {
            boolean mature;
            if (crop.isAgeableCrop()) {
                mature = block.getBlockData() instanceof Ageable ageable && ageable.getAge() >= ageable.getMaximumAge();
            } else if (crop == CropType.MELON || crop == CropType.PUMPKIN) {
                mature = PlotScanner.hasAttachedStem(block.getWorld(), crop, block.getX(), block.getY(), block.getZ());
            } else {
                mature = true;
            }
            if (mature && seedManager.rollDrop()) {
                block.getWorld().dropItemNaturally(block.getLocation().add(0.5, 0.2, 0.5), seedManager.createSeed(crop, 1));
                Player p = event.getPlayer();
                p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.8f, 1.4f);
                messages.send(p, "seeds.rare-drop", Map.of("crop", TextUtil.formatCropName(crop)));
            }
        });

        golemManager.onBlockChanged(block, false);
        if ((block.getType() == Material.ATTACHED_MELON_STEM || block.getType() == Material.ATTACHED_PUMPKIN_STEM)
                && block.getBlockData() instanceof Directional dir) {
            golemManager.onBlockChanged(block.getRelative(dir.getFacing()), false);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        golemManager.onBlockChanged(event.getBlock(), true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockGrow(BlockGrowEvent event) {
        var oldType = event.getBlock().getType();
        var newType = event.getNewState().getType();
        if (oldType == newType) {
            return;
        }
        // Only rescan when a new block type appears (e.g. AIR -> MELON/PUMPKIN or BAMBOO_SAPLING -> BAMBOO),
        // skipping vertical stalk growth above an already-counted base.
        if (CustomSeedManager.cropFromBlockMaterial(newType).isPresent()) {
            Block below = event.getBlock().getRelative(BlockFace.DOWN);
            if (below.getType() == newType && below.getRelative(BlockFace.DOWN).getType() == newType) {
                return;
            }
            golemManager.onBlockChanged(event.getBlock(), false);
        }
    }

    private Optional<GolemData> findGolemForHolder(InventoryHolder holder) {
        if (holder instanceof Container container) {
            return chestManager.getGolemForChest(container.getBlock());
        }
        if (holder instanceof DoubleChest dc) {
            if (dc.getLeftSide() instanceof Chest left) {
                Optional<GolemData> opt = chestManager.getGolemForChest(left.getBlock());
                if (opt.isPresent()) return opt;
            }
            if (dc.getRightSide() instanceof Chest right) {
                return chestManager.getGolemForChest(right.getBlock());
            }
        }
        return Optional.empty();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onInventoryOpen(InventoryOpenEvent event) {
        findGolemForHolder(event.getInventory().getHolder()).ifPresent(golem -> {
            golemManager.revalidateIfStale(golem);
            chestManager.onChestOpened(event.getPlayer().getUniqueId(), golem);
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInventoryClose(InventoryCloseEvent event) {
        InventoryHolder holder = event.getInventory().getHolder();
        if (holder instanceof GolemGui.Holder guiHolder && event.getPlayer() instanceof Player player) {
            golemGui.onClose(player, guiHolder.getGolemId());
            return;
        }
        chestManager.onChestClosed(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHopperMove(InventoryMoveItemEvent event) {
        // Prevent hoppers from pulling out of Golem-linked Copper Chests (single or double)
        if (findGolemForHolder(event.getSource().getHolder()).isPresent()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGolemDamage(EntityDamageEvent event) {
        if (golemManager.isGolemEntity(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplosion(EntityExplodeEvent event) {
        event.blockList().removeIf(chestManager::isLinkedChest);
        for (Block b : event.blockList()) {
            golemManager.onBlockChanged(b, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().removeIf(chestManager::isLinkedChest);
        for (Block b : event.blockList()) {
            golemManager.onBlockChanged(b, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPiston(BlockPistonExtendEvent event) {
        for (Block b : event.getBlocks()) {
            if (chestManager.isLinkedChest(b)) {
                event.setCancelled(true);
                return;
            }
        }
        for (Block b : event.getBlocks()) {
            golemManager.onBlockChanged(b, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        for (Block b : event.getBlocks()) {
            if (chestManager.isLinkedChest(b)) {
                event.setCancelled(true);
                return;
            }
        }
        for (Block b : event.getBlocks()) {
            golemManager.onBlockChanged(b, false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPrepareCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (golemManager.isGolemItem(item) || seedManager.isCustomSeed(item) || chestManager.isCondensedCrop(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onConsumeCustomItem(PlayerItemConsumeEvent event) {
        ItemStack item = event.getItem();
        if (seedManager.isCustomSeed(item) || chestManager.isCondensedCrop(item)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerLeash(PlayerLeashEntityEvent event) {
        if (golemManager.isGolemEntity(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockShear(BlockShearEntityEvent event) {
        if (golemManager.isGolemEntity(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChunkLoad(ChunkLoadEvent event) {
        golemManager.onChunkLoad(event.getChunk());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        golemManager.updatePlayerPosition(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerMove(PlayerMoveEvent event) {
        var from = event.getFrom();
        var to = event.getTo();
        if (to == null || (from.getBlockX() == to.getBlockX() && from.getBlockY() == to.getBlockY() && from.getBlockZ() == to.getBlockZ())) {
            return;
        }
        golemManager.updatePlayerPosition(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlayerTeleport(PlayerTeleportEvent event) {
        golemManager.updatePlayerPosition(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerChangedWorld(PlayerChangedWorldEvent event) {
        golemManager.updatePlayerPosition(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        golemManager.removePlayerPosition(event.getPlayer().getUniqueId());
        golemGui.onQuit(event.getPlayer());
        chestManager.onChestClosed(event.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLiquidFlow(BlockFromToEvent event) {
        golemManager.onBlockChanged(event.getToBlock(), false);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockFade(BlockFadeEvent event) {
        golemManager.onBlockChanged(event.getBlock(), false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityChangeBlock(EntityChangeBlockEvent event) {
        // Prevent vanilla Copper Golem statue oxidation from turning our Golem into a block
        if (golemManager.isGolemEntity(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (chestManager.isLinkedChest(event.getBlock())) {
            event.setCancelled(true);
            return;
        }
        golemManager.onBlockChanged(event.getBlock(), false);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (golemManager.isGolemEntity(event.getEntered())) {
            event.setCancelled(true);
        }
    }
}
