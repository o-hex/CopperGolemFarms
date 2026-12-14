package dev.hex.coppergolems.gui;

import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.storage.ChestManager;
import dev.hex.coppergolems.util.MessageManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;

public final class GolemGui {
    public enum Screen {
        MAIN,
        BUFFER
    }

    // Row 0: 5 evenly spaced top-bar slots (0, 2, 4, 6, 8)
    private static final int SLOT_CHEST_STATUS = 0;
    private static final int SLOT_OUTPUT_STATS = 2;
    private static final int SLOT_OPEN_BUFFER = 4;
    private static final int SLOT_SHARDS = 6;
    private static final int SLOT_PICKUP = 8;

    // Rows 2, 3, 4: 3 symmetrical BTD6 upgrade tracks
    // [col 0 = Track Icon / Barrier] [1..5 = Lime/Yellow/Red pips] [6 = Light Blue OC pip] [7 = spacer] [8 = Barrier/Blaze Powder]
    private static final int ROW_A_START = 18;
    private static final int ROW_B_START = 27;
    private static final int ROW_C_START = 36;

    // Full Buffer sub-screen (36 slots): slots 0..23 = up to 24 buffer slots, 27 = Back, 31 = Collect All
    private static final int FULL_BUF_SLOTS = 24;
    private static final int SLOT_BUF_BACK = 27;
    private static final int SLOT_BUF_COLLECT_ALL = 31;

    private static final TextColor COPPER = TextColor.fromHexString("#E08E45");
    private static final TextColor SAND = TextColor.fromHexString("#F3D5B5");
    private static final TextColor AMBER = TextColor.fromHexString("#F6C177");
    private static final TextColor MINT = TextColor.fromHexString("#7BD389");
    private static final TextColor CORAL = TextColor.fromHexString("#E06C75");
    private static final TextColor SKY = TextColor.fromHexString("#7CC6FE");
    private static final TextColor VIOLET = TextColor.fromHexString("#C792EA");
    private static final TextColor MUTED = TextColor.fromHexString("#A89F96");

    private final Plugin plugin;
    private final GolemManager golemManager;
    private final ChestManager chestManager;
    private final ShardManager shardManager;
    private final MessageManager messages;
    private final GuiConfig guiConfig;

    private final Map<UUID, UUID> activeViewers = new HashMap<>();
    private BukkitTask liveRefreshTask;

    public GolemGui(
            Plugin plugin,
            GolemManager golemManager,
            ChestManager chestManager,
            ShardManager shardManager,
            MessageManager messages,
            GuiConfig guiConfig
    ) {
        this.plugin = plugin;
        this.golemManager = golemManager;
        this.chestManager = chestManager;
        this.shardManager = shardManager;
        this.messages = messages;
        this.guiConfig = guiConfig;
    }

    public void startLiveRefresh() {
        liveRefreshTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            if (activeViewers.isEmpty()) return;
            long now = System.currentTimeMillis();
            for (var entry : new ArrayList<>(activeViewers.entrySet())) {
                UUID golemId = entry.getKey();
                Player player = Bukkit.getPlayer(entry.getValue());
                GolemData golem = golemManager.getGolemById(golemId);
                if (player == null || !player.isOnline() || golem == null) {
                    activeViewers.remove(golemId);
                    continue;
                }
                Inventory top = player.getOpenInventory().getTopInventory();
                if (top.getHolder() instanceof Holder h && h.getGolemId().equals(golemId)) {
                    chestManager.flushToChest(golem, now, false);
                    if (h.getScreen() == Screen.MAIN) {
                        populateMain(top, player, golem);
                    } else {
                        populateBuffer(top, golem);
                    }
                    golemManager.updateDisplay(golem);
                } else {
                    activeViewers.remove(golemId);
                }
            }
        }, 20L, 20L);
    }

    public void stopLiveRefresh() {
        if (liveRefreshTask != null) {
            liveRefreshTask.cancel();
            liveRefreshTask = null;
        }
        activeViewers.clear();
    }

    public static final class Holder implements InventoryHolder {
        private final UUID golemId;
        private final Screen screen;
        private Inventory inventory;

        public Holder(UUID golemId, Screen screen) {
            this.golemId = golemId;
            this.screen = screen;
        }

        public UUID getGolemId() { return golemId; }
        public Screen getScreen() { return screen; }

        @Override
        public Inventory getInventory() { return inventory; }

        void setInventory(Inventory inventory) { this.inventory = inventory; }
    }

    public void open(Player player, GolemData golem) {
        if (!acquireViewerLock(player, golem)) return;
        Holder holder = new Holder(golem.getId(), Screen.MAIN);
        String rawCrop = golem.getCropType().name().replace('_', ' ').toLowerCase();
        String niceCrop = golem.isSupport() ? "Support" : Character.toUpperCase(rawCrop.charAt(0)) + rawCrop.substring(1);
        Component title = guiConfig.get("titles.main", Map.of("crop", niceCrop));
        Inventory inv = Bukkit.createInventory(holder, 54, title);
        holder.setInventory(inv);
        populateMain(inv, player, golem);
        player.openInventory(inv);
    }

    public void openBuffer(Player player, GolemData golem) {
        if (!acquireViewerLock(player, golem)) return;
        Holder holder = new Holder(golem.getId(), Screen.BUFFER);
        Component title = guiConfig.get("titles.buffer");
        Inventory inv = Bukkit.createInventory(holder, 36, title);
        holder.setInventory(inv);
        populateBuffer(inv, golem);
        player.openInventory(inv);
    }

    private boolean acquireViewerLock(Player player, GolemData golem) {
        UUID existingViewer = activeViewers.get(golem.getId());
        if (existingViewer != null && !existingViewer.equals(player.getUniqueId())) {
            Player other = Bukkit.getPlayer(existingViewer);
            if (other != null && other.isOnline()
                    && other.getOpenInventory().getTopInventory().getHolder() instanceof Holder h
                    && h.getGolemId().equals(golem.getId())) {
                messages.send(player, "golem.busy");
                return false;
            }
        }
        activeViewers.put(golem.getId(), player.getUniqueId());
        return true;
    }

    public void onClose(Player player, UUID golemId) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (!player.isOnline()) {
                activeViewers.remove(golemId, player.getUniqueId());
                return;
            }
            Inventory top = player.getOpenInventory().getTopInventory();
            if (!(top.getHolder() instanceof Holder h && h.getGolemId().equals(golemId))) {
                activeViewers.remove(golemId, player.getUniqueId());
            }
        });
    }

    private void populateMain(Inventory inv, Player player, GolemData golem) {
        ItemStack darkGlass = makeItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, darkGlass);
        }

        int plotSide = golem.getRadius() * 2 + 1;
        String rawCrop = golem.getCropType().name().replace('_', ' ').toLowerCase();
        String niceCrop = Character.toUpperCase(rawCrop.charAt(0)) + rawCrop.substring(1);

        // Row 0: 5 evenly spaced top-bar slots (0, 2, 4, 6, 8)
        int chestCount = golem.getLinkedChests().size();
        String statusTag = chestManager.isChestFull(golem)
                ? "<#E06C75>All Full"
                : "<#7BD389>Linked (" + chestCount + " / 16)";
        List<Component> chestLore = golem.hasLinkedChest()
                ? guiConfig.getList("buttons.chest-status.lore-linked", Map.of("status", statusTag))
                : guiConfig.getList("buttons.chest-status.lore-unlinked");
        inv.setItem(SLOT_CHEST_STATUS, makeItem(
                Material.COPPER_CHEST,
                guiConfig.get("buttons.chest-status.name"),
                chestLore,
                false
        ));

        double perSec = golem.getCachedRatePerSec();
        List<Component> prodLore;
        if (golem.isSupport()) {
            int pct = (int) Math.round((golem.getSupportMultiplier() - 1.0) * 100.0);
            prodLore = guiConfig.getList("buttons.support-stats.lore", Map.of(
                    "range", plotSide + "x" + plotSide,
                    "aura_pct", String.valueOf(pct),
                    "boosted", String.valueOf(golem.getValidTiles())
            ));
        } else {
            String overlapStr = (golem.getOverlapEfficiency() < 0.995 ? "<#E06C75>" : "<#7BD389>")
                    + String.format("%.0f%%", golem.getOverlapEfficiency() * 100.0);
            String boostStr = (golem.getSupportMultiplier() > 1.005 ? "<#7CC6FE>" : "<#A89F96>")
                    + String.format("+%.0f%%", (golem.getSupportMultiplier() - 1.0) * 100.0);
            prodLore = guiConfig.getList("buttons.production-stats.lore", Map.of(
                    "crop", niceCrop,
                    "range", plotSide + "x" + plotSide,
                    "tiles", String.valueOf(golem.getValidTiles()),
                    "overlap", overlapStr,
                    "boost", boostStr,
                    "rate_sec", String.format("%.2f", perSec),
                    "rate_hr", String.format("%.0f", perSec * 3600.0),
                    "oc", String.valueOf(golem.getTotalOverclocks())
            ));
        }

        inv.setItem(SLOT_OUTPUT_STATS, makeItem(
                golem.isSupport() ? Material.BEACON : golem.getCropType().getDropMaterial(),
                guiConfig.get(golem.isSupport() ? "buttons.support-stats.name" : "buttons.production-stats.name"),
                prodLore,
                false
        ));

        int buf = golem.getInternalBufferCount();
        int maxBuf = chestManager.getBufferMaxItems(golem);
        String storedTag = (buf > 0 ? "<#7BD389>" : "<#A89F96>") + buf;
        inv.setItem(SLOT_OPEN_BUFFER, makeItem(
                buf > 0 ? Material.CHEST_MINECART : Material.MINECART,
                guiConfig.get("buttons.internal-buffer.name"),
                guiConfig.getList("buttons.internal-buffer.lore", Map.of("stored", storedTag, "max", String.valueOf(maxBuf))),
                false
        ));

        inv.setItem(SLOT_SHARDS, makeItem(
                Material.AMETHYST_SHARD,
                guiConfig.get("buttons.shards.name"),
                guiConfig.getList("buttons.shards.lore", Map.of("shards", String.valueOf(shardManager.getShards(player.getUniqueId())))),
                false
        ));

        inv.setItem(SLOT_PICKUP, makeItem(
                Material.COPPER_BLOCK,
                guiConfig.get("buttons.pickup.name"),
                guiConfig.getList("buttons.pickup.lore"),
                false
        ));

        // Rows 2, 3, 4: Symmetrical BTD6 upgrade tracks
        renderPathRow(inv, player, golem, UpgradeTree.Path.A, ROW_A_START,
                Material.GOLDEN_HOE,
                String.format("Current speed: %.2fx", UpgradeTree.speedMultiplier(golem.getEffectiveA())));

        renderPathRow(inv, player, golem, UpgradeTree.Path.B, ROW_B_START,
                Material.SPYGLASS,
                String.format("Current range: %dx%d · %.2fx yield", plotSide, plotSide, UpgradeTree.tileYieldMultiplier(golem.getEffectiveB())));

        int bufSlots = chestManager.getBufferMaxItems(golem) / 64;
        String cDesc = switch (Math.min(5, golem.getEffectiveC())) {
            case 0, 1 -> "Current buffer: " + bufSlots + " slots";
            case 2 -> "Current buffer: " + bufSlots + " slots · Block Compactor (9x)";
            case 3, 4 -> "Current buffer: " + bufSlots + " slots · Super Compactor (160x)";
            default -> "Current buffer: " + bufSlots + " slots · Overflow → Shards";
        };
        renderPathRow(inv, player, golem, UpgradeTree.Path.C, ROW_C_START,
                Material.CHEST, cDesc);
    }

    private void renderPathRow(
            Inventory inv,
            Player player,
            GolemData golem,
            UpgradeTree.Path path,
            int rowStart,
            Material icon,
            String effectSummary
    ) {
        int base = golem.getBaseLevel(path);
        int oc = golem.getOcLevel(path);
        int a = golem.getPathA(), b = golem.getPathB(), c = golem.getPathC();
        boolean canNormal = UpgradeTree.canUpgradeNormal(a, b, c, path);
        boolean maxedBase = UpgradeTree.isMaxedBase(a, b, c);
        int maxAllowed = computeMaxAllowedNormalTier(a, b, c, path);
        String trackName = UpgradeTree.trackTitle(path);

        boolean completelyLockedTrack = (base == 0 && maxAllowed == 0);
        boolean trackAtCap = (!canNormal && base > 0);

        String buttonTitle;
        List<Component> upgradeLore = new ArrayList<>();

        if (canNormal) {
            UpgradeTree.UpgradeInfo nextInfo = UpgradeTree.upgradeInfo(path, base + 1);
            buttonTitle = nextInfo.name();
            int cropCost = UpgradeTree.cropCostForNextLevel(base);
            long shardCost = UpgradeTree.shardCostForNextLevel(base);
            int haveCrops = countCrops(player, golem.getCropType().getDropMaterial());
            long haveShards = shardManager.getShards(player.getUniqueId());
            boolean affordable = haveCrops >= cropCost && haveShards >= shardCost;

            upgradeLore.add(Component.text(nextInfo.description(), SAND).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.text(effectSummary, MUTED).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.empty());
            upgradeLore.add(kv("Crops", haveCrops + " / " + cropCost, haveCrops >= cropCost ? MINT : CORAL));
            if (shardCost > 0) {
                upgradeLore.add(kv("Shards", haveShards + " / " + shardCost, haveShards >= shardCost ? VIOLET : CORAL));
            }
            upgradeLore.add(Component.empty());
            upgradeLore.add(Component.text(affordable ? "Click to upgrade" : "Insufficient resources", affordable ? MINT : CORAL)
                    .decoration(TextDecoration.ITALIC, false));
        } else if (completelyLockedTrack) {
            buttonTitle = trackName + " (Locked)";
            upgradeLore.add(Component.text("Track locked by other upgrades", CORAL).decoration(TextDecoration.ITALIC, false));
        } else {
            // Maxed at 5 or capped at 2 — keep actual track icon (NOT a barrier!)
            buttonTitle = UpgradeTree.upgradeInfo(path, base).name();
            upgradeLore.add(Component.text(effectSummary, SAND).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.empty());
            upgradeLore.add(Component.text(
                    base >= UpgradeTree.MAIN_CAP ? "Max tier reached" : "Crosspath limit reached",
                    AMBER
            ).decoration(TextDecoration.ITALIC, false));
        }

        // Col 0: Always keep track icon unless entire track is locked at 0; glint when maxed at cap
        inv.setItem(rowStart, makeItem(
                completelyLockedTrack ? Material.BARRIER : icon,
                Component.text(buttonTitle, completelyLockedTrack ? MUTED : COPPER).decoration(TextDecoration.ITALIC, false),
                upgradeLore,
                trackAtCap
        ));

        // Cols 1..5: 5-pip progress bar (Lime = owned, Yellow = available, Red = locked)
        for (int tier = 1; tier <= 5; tier++) {
            UpgradeTree.UpgradeInfo info = UpgradeTree.upgradeInfo(path, tier);
            Material paneMat;
            Component pipName;
            List<Component> pipLore = new ArrayList<>();
            pipLore.add(Component.text(info.description(), SAND).decoration(TextDecoration.ITALIC, false));

            if (tier <= base) {
                paneMat = Material.LIME_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), MINT).decoration(TextDecoration.ITALIC, false);
                pipLore.add(Component.empty());
                pipLore.add(Component.text("Owned", MINT).decoration(TextDecoration.ITALIC, false));
            } else if (tier <= maxAllowed) {
                paneMat = Material.YELLOW_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), AMBER).decoration(TextDecoration.ITALIC, false);
                int cropCost = UpgradeTree.cropCostForNextLevel(tier - 1);
                long shardCost = UpgradeTree.shardCostForNextLevel(tier - 1);
                pipLore.add(Component.empty());
                pipLore.add(kv("Cost", cropCost + " crops" + (shardCost > 0 ? " + " + shardCost + " Shards" : ""), AMBER));
                if (tier == base + 1) {
                    pipLore.add(Component.text("Click to upgrade", MINT).decoration(TextDecoration.ITALIC, false));
                }
            } else {
                paneMat = Material.RED_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), CORAL).decoration(TextDecoration.ITALIC, false);
                pipLore.add(Component.empty());
                pipLore.add(Component.text("Locked", CORAL).decoration(TextDecoration.ITALIC, false));
            }
            inv.setItem(rowStart + tier, makeItem(paneMat, pipName, pipLore, false));
        }

        // Col 6: Orange Overclock status pip
        if (oc > 0) {
            ItemStack ocPip = makeItem(
                    Material.ORANGE_STAINED_GLASS_PANE,
                    Component.text("Overclock +" + oc + " · " + trackName, AMBER).decoration(TextDecoration.ITALIC, false),
                    List.of(Component.text(UpgradeTree.upgradeInfo(path, 6).description(), SAND).decoration(TextDecoration.ITALIC, false)),
                    true
            );
            ocPip.setAmount(Math.min(64, oc));
            inv.setItem(rowStart + 6, ocPip);
        }

        // Col 8: Barrier until Overclocking unlocks -> Blaze Powder once maxed!
        int totalOc = golem.getTotalOverclocks();
        long ocCost = UpgradeTree.overclockShardCost(totalOc);
        double chance = UpgradeTree.overclockSuccessChance(totalOc);
        long haveShards = shardManager.getShards(player.getUniqueId());

        List<Component> ocLore = new ArrayList<>();
        if (!maxedBase) {
            ocLore.add(Component.text("Max out all available upgrades", MUTED).decoration(TextDecoration.ITALIC, false));
            ocLore.add(Component.text("to unlock Overclocking", MUTED).decoration(TextDecoration.ITALIC, false));
        } else {
            ocLore.add(Component.text(UpgradeTree.upgradeInfo(path, 6).description(), SAND).decoration(TextDecoration.ITALIC, false));
            ocLore.add(Component.empty());
            ocLore.add(kv("Current OC", "+" + oc, SKY));
            ocLore.add(kv("Shard Cost", haveShards + " / " + ocCost, haveShards >= ocCost ? VIOLET : CORAL));
            ocLore.add(kv("Success Rate", String.format("%.0f%%", chance * 100.0), chance >= 0.5 ? MINT : AMBER));
            ocLore.add(Component.text("Fail: Lose Shards & -1 OC (base safe)", CORAL).decoration(TextDecoration.ITALIC, false));
            ocLore.add(Component.empty());
            ocLore.add(Component.text(haveShards >= ocCost ? "Click to gamble Overclock" : "Not enough Shards", haveShards >= ocCost ? AMBER : CORAL)
                    .decoration(TextDecoration.ITALIC, false));
        }

        inv.setItem(rowStart + 8, makeItem(
                maxedBase ? Material.BLAZE_POWDER : Material.BARRIER,
                Component.text("Overclock · " + trackName, maxedBase ? AMBER : MUTED).decoration(TextDecoration.ITALIC, false),
                ocLore,
                maxedBase && haveShards >= ocCost
        ));
    }

    private static int computeMaxAllowedNormalTier(int a, int b, int c, UpgradeTree.Path path) {
        int cur = UpgradeTree.levelOf(a, b, c, path);
        int nonZeroOther = 0;
        if (path != UpgradeTree.Path.A && a > 0) nonZeroOther++;
        if (path != UpgradeTree.Path.B && b > 0) nonZeroOther++;
        if (path != UpgradeTree.Path.C && c > 0) nonZeroOther++;
        if (cur == 0 && nonZeroOther >= 2) {
            return 0;
        }
        boolean anotherAboveCross = (path != UpgradeTree.Path.A && a > UpgradeTree.CROSS_CAP)
                || (path != UpgradeTree.Path.B && b > UpgradeTree.CROSS_CAP)
                || (path != UpgradeTree.Path.C && c > UpgradeTree.CROSS_CAP);
        return anotherAboveCross ? UpgradeTree.CROSS_CAP : UpgradeTree.MAIN_CAP;
    }

    private void populateBuffer(Inventory inv, GolemData golem) {
        ItemStack darkGlass = makeItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, darkGlass);
        }

        int unlockedSlots = Math.min(FULL_BUF_SLOTS, chestManager.getBufferMaxItems(golem) / 64);
        Material drop = golem.getCropType().getDropMaterial();
        int maxStack = drop.getMaxStackSize();
        int remaining = golem.getInternalBufferCount();

        for (int i = 0; i < FULL_BUF_SLOTS; i++) {
            if (i >= unlockedSlots) {
                inv.setItem(i, makeItem(
                        Material.RED_STAINED_GLASS_PANE,
                        Component.text("Locked Buffer Slot", CORAL).decoration(TextDecoration.ITALIC, false),
                        List.of(Component.text("Upgrade Logistics to unlock", MUTED).decoration(TextDecoration.ITALIC, false)),
                        false
                ));
            } else if (remaining > 0) {
                int amt = Math.min(remaining, maxStack);
                inv.setItem(i, new ItemStack(drop, amt));
                remaining -= amt;
            } else {
                inv.setItem(i, null);
            }
        }

        inv.setItem(SLOT_BUF_BACK, makeItem(
                Material.ARROW,
                guiConfig.get("buttons.back.name"),
                guiConfig.getList("buttons.back.lore"),
                false
        ));

        int buf = golem.getInternalBufferCount();
        int maxBuf = chestManager.getBufferMaxItems(golem);
        String storedTag = (buf > 0 ? "<#7BD389>" : "<#A89F96>") + buf;
        inv.setItem(SLOT_BUF_COLLECT_ALL, makeItem(
                buf > 0 ? Material.HOPPER_MINECART : Material.MINECART,
                guiConfig.get("buttons.collect-all.name"),
                guiConfig.getList("buttons.collect-all.lore", Map.of("stored", storedTag, "max", String.valueOf(maxBuf))),
                false
        ));
    }

    public void handleClick(Player player, Holder holder, int slot, Inventory topInv, boolean isShiftClick) {
        GolemData golem = golemManager.getGolemById(holder.getGolemId());
        if (golem == null) {
            player.closeInventory();
            return;
        }

        if (holder.getScreen() == Screen.BUFFER) {
            handleBufferClick(player, golem, slot, topInv);
            return;
        }

        // Main screen top bar
        if (slot == SLOT_OUTPUT_STATS) {
            player.closeInventory();
            golemManager.showRadiusPreview(player, golem);
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_CHIME, 0.7f, 1.2f);
            return;
        }

        if (slot == SLOT_PICKUP) {
            player.closeInventory();
            golemManager.pickupGolem(player, golem);
            messages.send(player, "golem.picked-up");
            return;
        }

        if (slot == SLOT_OPEN_BUFFER) {
            if (isShiftClick) {
                collectAllBuffer(player, golem);
                populateMain(topInv, player, golem);
            } else {
                openBuffer(player, golem);
            }
            return;
        }

        // Track A row (18..23 = upgrade, 26 = overclock)
        if (slot >= ROW_A_START && slot <= ROW_A_START + 5) { tryNormalUpgrade(player, golem, UpgradeTree.Path.A); return; }
        if (slot == ROW_A_START + 8) { tryOverclock(player, golem, UpgradeTree.Path.A); return; }

        // Track B row (27..32 = upgrade, 35 = overclock)
        if (slot >= ROW_B_START && slot <= ROW_B_START + 5) { tryNormalUpgrade(player, golem, UpgradeTree.Path.B); return; }
        if (slot == ROW_B_START + 8) { tryOverclock(player, golem, UpgradeTree.Path.B); return; }

        // Track C row (36..41 = upgrade, 44 = overclock)
        if (slot >= ROW_C_START && slot <= ROW_C_START + 5) { tryNormalUpgrade(player, golem, UpgradeTree.Path.C); return; }
        if (slot == ROW_C_START + 8) { tryOverclock(player, golem, UpgradeTree.Path.C); }
    }

    private void handleBufferClick(Player player, GolemData golem, int slot, Inventory topInv) {
        if (slot == SLOT_BUF_BACK) {
            open(player, golem);
            return;
        }
        if (slot == SLOT_BUF_COLLECT_ALL) {
            collectAllBuffer(player, golem);
            populateBuffer(topInv, golem);
            return;
        }
        if (slot >= 0 && slot < FULL_BUF_SLOTS) {
            withdrawSingleSlot(player, golem, slot);
            populateBuffer(topInv, golem);
        }
    }

    private void withdrawSingleSlot(Player player, GolemData golem, int slotIndex) {
        int buf = golem.getInternalBufferCount();
        if (buf <= 0) return;

        Material drop = golem.getCropType().getDropMaterial();
        int maxStack = drop.getMaxStackSize();
        int offset = slotIndex * maxStack;
        if (offset >= buf) return;

        int stackAmt = Math.min(buf - offset, maxStack);
        golem.setInternalBufferCount(buf - stackAmt);
        golemManager.persist(golem);

        Map<Integer, ItemStack> leftover = player.getInventory().addItem(new ItemStack(drop, stackAmt));
        if (!leftover.isEmpty()) {
            int notAdded = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
            golem.setInternalBufferCount(golem.getInternalBufferCount() + notAdded);
            golemManager.persist(golem);
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.15f);
    }

    private void collectAllBuffer(Player player, GolemData golem) {
        int buf = golem.getInternalBufferCount();
        if (buf <= 0) return;
        Material drop = golem.getCropType().getDropMaterial();

        golem.setInternalBufferCount(0);
        golemManager.persist(golem);

        int remaining = buf;
        while (remaining > 0) {
            int stackSize = Math.min(remaining, drop.getMaxStackSize());
            Map<Integer, ItemStack> leftover = player.getInventory().addItem(new ItemStack(drop, stackSize));
            if (leftover.isEmpty()) {
                remaining -= stackSize;
            } else {
                int notAdded = leftover.values().stream().mapToInt(ItemStack::getAmount).sum();
                remaining -= (stackSize - notAdded);
                break;
            }
        }
        if (remaining > 0) {
            golem.setInternalBufferCount(remaining);
            golemManager.persist(golem);
        }
        player.playSound(player.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.7f, 1.1f);
    }

    private void tryNormalUpgrade(Player player, GolemData golem, UpgradeTree.Path path) {
        if (!UpgradeTree.canUpgradeNormal(golem.getPathA(), golem.getPathB(), golem.getPathC(), path)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        int cur = golem.getBaseLevel(path);
        int cropCost = UpgradeTree.cropCostForNextLevel(cur);
        long shardCost = UpgradeTree.shardCostForNextLevel(cur);
        Material cropMat = golem.getCropType().getDropMaterial();

        if (countCrops(player, cropMat) < cropCost) {
            messages.send(player, "golem.upgrade-need-crops", Map.of(
                    "cost", String.valueOf(cropCost),
                    "crop", cropMat.name().toLowerCase(),
                    "track", UpgradeTree.trackTitle(path)
            ));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        if (shardCost > 0 && shardManager.getShards(player.getUniqueId()) < shardCost) {
            messages.send(player, "golem.upgrade-need-shards", Map.of("cost", String.valueOf(shardCost)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        consumeCrops(player, cropMat, cropCost);
        if (shardCost > 0) {
            shardManager.spendShards(player.getUniqueId(), shardCost);
        }

        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        golem.setBaseLevel(path, cur + 1);
        if (path == UpgradeTree.Path.B) {
            golemManager.updateRadiusAndRescan(golem);
        } else {
            golemManager.revalidateIfStale(golem);
        }
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        String unlockedName = UpgradeTree.upgradeInfo(path, cur + 1).name();
        messages.send(player, "golem.upgrade-success", Map.of("upgrade", unlockedName));
        open(player, golem);
    }

    private void tryOverclock(Player player, GolemData golem, UpgradeTree.Path path) {
        if (!UpgradeTree.isMaxedBase(golem.getPathA(), golem.getPathB(), golem.getPathC())) {
            messages.send(player, "golem.oc-locked");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        int totalOc = golem.getTotalOverclocks();
        long cost = UpgradeTree.overclockShardCost(totalOc);
        if (!shardManager.spendShards(player.getUniqueId(), cost)) {
            messages.send(player, "golem.oc-need-shards", Map.of("cost", String.valueOf(cost)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        double chance = UpgradeTree.overclockSuccessChance(totalOc);
        boolean success = ThreadLocalRandom.current().nextDouble() < chance;

        if (success) {
            golem.setOcLevel(path, golem.getOcLevel(path) + 1);
            if (path == UpgradeTree.Path.B) {
                golemManager.updateRadiusAndRescan(golem);
            } else {
                golemManager.revalidateIfStale(golem);
            }
            player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.8f, 1.4f);
            player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.5f);
            messages.send(player, "golem.oc-success", Map.of(
                    "track", UpgradeTree.trackTitle(path),
                    "oc", String.valueOf(golem.getOcLevel(path))
            ));
        } else {
            int curOc = golem.getOcLevel(path);
            if (curOc > 0) {
                golem.setOcLevel(path, curOc - 1);
            }
            if (path == UpgradeTree.Path.B) {
                golemManager.updateRadiusAndRescan(golem);
            } else {
                golemManager.revalidateIfStale(golem);
            }
            player.playSound(player.getLocation(), Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 0.9f, 0.8f);
            player.getWorld().spawnParticle(Particle.LARGE_SMOKE, player.getLocation().add(0, 1, 0), 12, 0.3, 0.3, 0.3, 0.05);
            if (curOc > 0) {
                messages.send(player, "golem.oc-fail-drop", Map.of(
                        "cost", String.valueOf(cost),
                        "track", UpgradeTree.trackTitle(path)
                ));
            } else {
                messages.send(player, "golem.oc-fail", Map.of("cost", String.valueOf(cost)));
            }
        }
        open(player, golem);
    }

    private static int countCrops(Player player, Material mat) {
        int total = 0;
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && item.getType() == mat) {
                total += item.getAmount();
            }
        }
        return total;
    }

    private static void consumeCrops(Player player, Material mat, int needed) {
        int remaining = needed;
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (item != null && item.getType() == mat) {
                int take = Math.min(remaining, item.getAmount());
                item.setAmount(item.getAmount() - take);
                if (item.getAmount() <= 0) {
                    contents[i] = null;
                }
                remaining -= take;
            }
        }
        player.getInventory().setContents(contents);
    }

    private static Component kv(String key, String value, TextColor valueColor) {
        return Component.text(key + ": ", MUTED)
                .append(Component.text(value, valueColor))
                .decoration(TextDecoration.ITALIC, false);
    }

    private static ItemStack makeItem(Material mat, Component name, List<Component> lore, boolean glint) {
        ItemStack stack = new ItemStack(mat);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(name);
        if (!lore.isEmpty()) {
            meta.lore(lore);
        }
        if (glint) {
            meta.addEnchant(Enchantment.LUCK_OF_THE_SEA, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }
        stack.setItemMeta(meta);
        return stack;
    }
}
