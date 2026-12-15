package dev.hex.coppergolems.gui;

import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.item.CustomSeedManager;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.storage.ChestManager;
import dev.hex.coppergolems.util.MessageManager;
import dev.hex.coppergolems.util.TextUtil;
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
    private final CustomSeedManager seedManager;
    private final MessageManager messages;
    private final GuiConfig guiConfig;

    private final Map<UUID, UUID> activeViewers = new HashMap<>();
    private final Map<UUID, Long> pendingRecycleConfirm = new HashMap<>();
    private BukkitTask liveRefreshTask;
    private ItemStack darkGlass;

    public GolemGui(
            Plugin plugin,
            GolemManager golemManager,
            ChestManager chestManager,
            ShardManager shardManager,
            CustomSeedManager seedManager,
            MessageManager messages,
            GuiConfig guiConfig
    ) {
        this.plugin = plugin;
        this.golemManager = golemManager;
        this.chestManager = chestManager;
        this.shardManager = shardManager;
        this.seedManager = seedManager;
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
        if (golem.isSupport()) return;
        if (!acquireViewerLock(player, golem)) return;
        Holder holder = new Holder(golem.getId(), Screen.BUFFER);
        Component title = guiConfig.get("titles.buffer");
        Inventory inv = Bukkit.createInventory(holder, 36, title);
        holder.setInventory(inv);
        populateBuffer(inv, golem);
        player.openInventory(inv);
    }

    public boolean isLockedByOther(Player player, GolemData golem) {
        UUID existingViewer = activeViewers.get(golem.getId());
        if (existingViewer != null && !existingViewer.equals(player.getUniqueId())) {
            Player other = Bukkit.getPlayer(existingViewer);
            if (other != null && other.isOnline()
                    && other.getOpenInventory().getTopInventory().getHolder() instanceof Holder h
                    && h.getGolemId().equals(golem.getId())) {
                return true;
            }
            activeViewers.remove(golem.getId(), existingViewer);
        }
        return false;
    }

    public void forceClose(UUID golemId) {
        UUID viewerId = activeViewers.remove(golemId);
        if (viewerId != null) {
            Player viewer = Bukkit.getPlayer(viewerId);
            if (viewer != null && viewer.isOnline()
                    && viewer.getOpenInventory().getTopInventory().getHolder() instanceof Holder h
                    && h.getGolemId().equals(golemId)) {
                viewer.closeInventory();
            }
        }
    }

    public void onQuit(Player player) {
        activeViewers.values().removeIf(id -> id.equals(player.getUniqueId()));
    }

    private boolean acquireViewerLock(Player player, GolemData golem) {
        if (isLockedByOther(player, golem)) {
            messages.send(player, "golem.busy");
            return false;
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

    private ItemStack getDarkGlass() {
        if (darkGlass == null) {
            darkGlass = makeItem(Material.GRAY_STAINED_GLASS_PANE, Component.text(" "), List.of(), false);
        }
        return darkGlass;
    }

    private void populateMain(Inventory inv, Player player, GolemData golem) {
        ItemStack filler = getDarkGlass();
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        int plotSide = golem.getRadius() * 2 + 1;
        String niceCrop = TextUtil.formatCropName(golem.getCropType());

        // Row 0: 5 evenly spaced top-bar slots (0, 2, 4, 6, 8)
        if (golem.isSupport()) {
            inv.setItem(SLOT_CHEST_STATUS, makeItem(
                    Material.COPPER_CHEST,
                    Component.text("No Storage (Support)", MUTED).decoration(TextDecoration.ITALIC, false),
                    List.of(Component.text("Support Golems buff nearby Harvesters", MUTED).decoration(TextDecoration.ITALIC, false)),
                    false
            ));
        } else {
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
        }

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
                    + String.format(Locale.ROOT, "%.0f%%", golem.getOverlapEfficiency() * 100.0);
            String boostStr = (golem.getSupportMultiplier() > 1.005 ? "<#7CC6FE>" : "<#A89F96>")
                    + String.format(Locale.ROOT, "+%.0f%%", (golem.getSupportMultiplier() - 1.0) * 100.0);
            int essCount = golem.getEssenceCount();
            String essStr = essCount > 0
                    ? "<#7BD389>Attuned"
                    : "<#E06C75>Unattuned <#6E6762>(<#F6C177>Right-Click with Essence!<#6E6762>)";
            prodLore = guiConfig.getList("buttons.production-stats.lore", Map.of(
                    "crop", essCount > 0 ? niceCrop : "Unattuned",
                    "range", plotSide + "x" + plotSide,
                    "tiles", String.valueOf(golem.getValidTiles()),
                    "essence", essStr,
                    "overlap", overlapStr,
                    "boost", boostStr,
                    "rate_sec", String.format(Locale.ROOT, "%.2f", perSec),
                    "rate_hr", String.format(Locale.ROOT, "%.0f", perSec * 3600.0),
                    "oc", String.valueOf(golem.getTotalOverclocks())
            ));
        }

        inv.setItem(SLOT_OUTPUT_STATS, makeItem(
                golem.isSupport() ? Material.BEACON : golem.getCropType().getDropMaterial(),
                guiConfig.get(golem.isSupport() ? "buttons.support-stats.name" : "buttons.production-stats.name"),
                prodLore,
                false
        ));

        if (golem.isSupport()) {
            inv.setItem(SLOT_OPEN_BUFFER, makeItem(
                    Material.MINECART,
                    Component.text("No Buffer (Support)", MUTED).decoration(TextDecoration.ITALIC, false),
                    List.of(Component.text("Support Golems do not collect crops", MUTED).decoration(TextDecoration.ITALIC, false)),
                    false
            ));
        } else {
            int buf = golem.getInternalBufferCount();
            int maxBuf = chestManager.getBufferMaxItems(golem);
            String storedTag = (buf > 0 ? "<#7BD389>" : "<#A89F96>") + buf;
            inv.setItem(SLOT_OPEN_BUFFER, makeItem(
                    buf > 0 ? Material.CHEST_MINECART : Material.MINECART,
                    guiConfig.get("buttons.internal-buffer.name"),
                    guiConfig.getList("buttons.internal-buffer.lore", Map.of("stored", storedTag, "max", String.valueOf(maxBuf))),
                    false
            ));
        }

        inv.setItem(SLOT_SHARDS, makeItem(
                Material.AMETHYST_SHARD,
                guiConfig.get("buttons.shards.name"),
                guiConfig.getList("buttons.shards.lore", Map.of("shards", String.valueOf(shardManager.getShards(player.getUniqueId())))),
                false
        ));

        inv.setItem(SLOT_PICKUP, makeItem(
                Material.COPPER_GOLEM_STATUE,
                guiConfig.get("buttons.pickup.name"),
                guiConfig.getList("buttons.pickup.lore"),
                false
        ));

        // Rows 2, 3, 4: Symmetrical BTD6 upgrade tracks
        String summaryA = golem.isSupport()
                ? String.format(Locale.ROOT, "Current aura boost: +%d%%", Math.round(UpgradeTree.supportAuraBonus(golem.getEffectiveA()) * 100.0))
                : String.format(Locale.ROOT, "Current speed: %.2fx", UpgradeTree.speedMultiplier(golem.getEffectiveA()));
        renderPathRow(inv, player, golem, UpgradeTree.Path.A, ROW_A_START, Material.GOLDEN_HOE, summaryA);

        String summaryB = golem.isSupport()
                ? String.format(Locale.ROOT, "Current aura range: %dx%d (±%d Y)", plotSide, plotSide, UpgradeTree.cropVerticalRange(golem.getEffectiveB()) + 1)
                : String.format(Locale.ROOT, "Current range: %dx%d · %.2fx yield", plotSide, plotSide, UpgradeTree.tileYieldMultiplier(golem.getEffectiveB()));
        renderPathRow(inv, player, golem, UpgradeTree.Path.B, ROW_B_START, Material.SPYGLASS, summaryB);

        if (golem.isSupport()) {
            renderDisabledTrackRow(inv, ROW_C_START, "Logistics (N/A for Support)", "Support Golems only use Harvest Speed & Plot Mastery");
        } else {
            int bufSlots = chestManager.getBufferMaxItems(golem) / 64;
            String cDesc = switch (Math.min(5, golem.getEffectiveC())) {
                case 0, 1 -> "Current buffer: " + bufSlots + " slots";
                case 2 -> "Current buffer: " + bufSlots + " slots · Block Compactor (9x)";
                case 3, 4 -> "Current buffer: " + bufSlots + " slots · Super Compactor (160x)";
                default -> "Current buffer: " + bufSlots + " slots · Overflow → Shards";
            };
            renderPathRow(inv, player, golem, UpgradeTree.Path.C, ROW_C_START, Material.CHEST, cDesc);
        }
    }

    private void renderDisabledTrackRow(Inventory inv, int rowStart, String title, String desc) {
        ItemStack lockedIcon = makeItem(
                Material.BARRIER,
                Component.text(title, MUTED).decoration(TextDecoration.ITALIC, false),
                List.of(Component.text(desc, CORAL).decoration(TextDecoration.ITALIC, false)),
                false
        );
        inv.setItem(rowStart, lockedIcon);
        for (int tier = 1; tier <= 5; tier++) {
            inv.setItem(rowStart + tier, makeItem(
                    Material.RED_STAINED_GLASS_PANE,
                    Component.text(title, CORAL).decoration(TextDecoration.ITALIC, false),
                    List.of(Component.text(desc, MUTED).decoration(TextDecoration.ITALIC, false)),
                    false
            ));
        }
        inv.setItem(rowStart + 8, lockedIcon);
    }

    private UpgradeTree.UpgradeInfo resolveTrackInfo(UpgradeTree.Path path, int tier) {
        UpgradeTree.UpgradeInfo fallback = UpgradeTree.upgradeInfo(path, tier);
        String tierKey = tier <= 5 ? String.valueOf(tier) : "oc";
        String basePath = "tracks." + path.name() + ".tiers." + tierKey;
        String name = guiConfig.getRaw(basePath + ".name", fallback.name());
        String desc = guiConfig.getRaw(basePath + ".desc", fallback.description());
        return new UpgradeTree.UpgradeInfo(name, desc);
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
        String trackName = guiConfig.getRaw("tracks." + path.name() + ".title", UpgradeTree.trackTitle(path));

        boolean completelyLockedTrack = (base == 0 && maxAllowed == 0);
        boolean trackAtCap = (!canNormal && base > 0);

        String buttonTitle;
        List<Component> upgradeLore = new ArrayList<>();

        if (canNormal) {
            UpgradeTree.UpgradeInfo nextInfo = resolveTrackInfo(path, base + 1);
            buttonTitle = nextInfo.name();
            int cropCost = UpgradeTree.cropCostForNextLevel(base);
            long shardCost = UpgradeTree.shardCostForNextLevel(base);
            int deposited = golem.getUpgradeProgress(path);
            int inInv = countCrops(player, golem);
            long haveShards = shardManager.getShards(player.getUniqueId());
            boolean cropsReady = (deposited + inInv) >= cropCost;
            boolean affordable = cropsReady && haveShards >= shardCost;

            upgradeLore.add(Component.text(nextInfo.description(), SAND).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.text(effectSummary, MUTED).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.empty());
            String cropVal = deposited > 0
                    ? String.format("%,d / %,d (+%,d inv)", deposited, cropCost, inInv)
                    : String.format("%,d / %,d", inInv, cropCost);
            upgradeLore.add(kv("Crops", cropVal, cropsReady ? MINT : (inInv > 0 ? SAND : CORAL)));
            if (shardCost > 0) {
                upgradeLore.add(kv("Shards", haveShards + " / " + shardCost, haveShards >= shardCost ? VIOLET : CORAL));
            }
            upgradeLore.add(Component.empty());
            if (affordable) {
                upgradeLore.add(guiConfig.get("labels.click-to-upgrade"));
            } else if (inInv > 0 && deposited < cropCost) {
                upgradeLore.add(Component.text("Click to deposit crops", SAND).decoration(TextDecoration.ITALIC, false));
            } else {
                upgradeLore.add(guiConfig.get("labels.insufficient-resources"));
            }
        } else if (completelyLockedTrack) {
            buttonTitle = trackName + " (Locked)";
            upgradeLore.add(guiConfig.get("labels.track-locked"));
        } else {
            // Maxed at 5 or capped at 2 — keep actual track icon (NOT a barrier!)
            buttonTitle = resolveTrackInfo(path, base).name();
            upgradeLore.add(Component.text(effectSummary, SAND).decoration(TextDecoration.ITALIC, false));
            upgradeLore.add(Component.empty());
            upgradeLore.add(guiConfig.get(
                    base >= UpgradeTree.MAIN_CAP ? "labels.max-tier-reached" : "labels.crosspath-limit"
            ));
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
            UpgradeTree.UpgradeInfo info = resolveTrackInfo(path, tier);
            Material paneMat;
            Component pipName;
            List<Component> pipLore = new ArrayList<>();
            pipLore.add(Component.text(info.description(), SAND).decoration(TextDecoration.ITALIC, false));

            if (tier <= base) {
                paneMat = Material.LIME_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), MINT).decoration(TextDecoration.ITALIC, false);
                pipLore.add(Component.empty());
                pipLore.add(guiConfig.get("labels.owned"));
            } else if (tier <= maxAllowed) {
                paneMat = Material.YELLOW_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), AMBER).decoration(TextDecoration.ITALIC, false);
                int cropCost = UpgradeTree.cropCostForNextLevel(tier - 1);
                long shardCost = UpgradeTree.shardCostForNextLevel(tier - 1);
                pipLore.add(Component.empty());
                pipLore.add(kv("Cost", cropCost + " crops" + (shardCost > 0 ? " + " + shardCost + " Shards" : ""), AMBER));
                if (tier == base + 1) {
                    pipLore.add(guiConfig.get("labels.click-to-upgrade"));
                }
            } else {
                paneMat = Material.RED_STAINED_GLASS_PANE;
                pipName = Component.text(info.name(), CORAL).decoration(TextDecoration.ITALIC, false);
                pipLore.add(Component.empty());
                pipLore.add(guiConfig.get("labels.locked"));
            }
            inv.setItem(rowStart + tier, makeItem(paneMat, pipName, pipLore, false));
        }

        // Col 6: Orange Overclock status pip
        UpgradeTree.UpgradeInfo ocInfo = resolveTrackInfo(path, 6);
        if (oc > 0) {
            ItemStack ocPip = makeItem(
                    Material.ORANGE_STAINED_GLASS_PANE,
                    Component.text("Overclock +" + oc + " · " + trackName, AMBER).decoration(TextDecoration.ITALIC, false),
                    List.of(Component.text(ocInfo.description(), SAND).decoration(TextDecoration.ITALIC, false)),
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

        List<Component> ocLore;
        if (!maxedBase) {
            ocLore = guiConfig.getList("labels.oc-locked-lore");
        } else {
            String shardsHaveStr = (haveShards >= ocCost ? "<#C792EA>" : "<#E06C75>") + haveShards;
            String chanceStr = (chance >= 0.5 ? "<#7BD389>" : "<#F6C177>") + String.format(Locale.ROOT, "%.0f", chance * 100.0);
            String actionStr = guiConfig.getRaw(
                    haveShards >= ocCost ? "labels.oc-click-gamble" : "labels.oc-not-enough-shards",
                    haveShards >= ocCost ? "<#F6C177>Click to gamble Overclock" : "<#E06C75>Not enough Shards"
            );
            ocLore = guiConfig.getList("labels.oc-unlocked-lore", Map.of(
                    "desc", ocInfo.description(),
                    "oc", String.valueOf(oc),
                    "shards_have", shardsHaveStr,
                    "shards_cost", String.valueOf(ocCost),
                    "chance", chanceStr,
                    "action", actionStr
            ));
        }

        inv.setItem(rowStart + 8, makeItem(
                maxedBase ? Material.BLAZE_POWDER : Material.BARRIER,
                Component.text(ocInfo.name(), maxedBase ? AMBER : MUTED).decoration(TextDecoration.ITALIC, false),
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
        ItemStack filler = getDarkGlass();
        for (int i = 0; i < inv.getSize(); i++) {
            inv.setItem(i, filler);
        }

        int unlockedSlots = Math.min(FULL_BUF_SLOTS, chestManager.getBufferMaxItems(golem) / 64);
        Material drop = golem.getCropType().getDropMaterial();
        int maxStack = drop.getMaxStackSize();
        int remaining = golem.getInternalBufferCount();

        for (int i = 0; i < FULL_BUF_SLOTS; i++) {
            if (i >= unlockedSlots) {
                inv.setItem(i, makeItem(
                        Material.RED_STAINED_GLASS_PANE,
                        guiConfig.get("buttons.locked-buffer-slot.name"),
                        guiConfig.getList("buttons.locked-buffer-slot.lore"),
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
        if (golem == null || !acquireViewerLock(player, golem)) {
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
            if (isShiftClick) {
                long now = System.currentTimeMillis();
                Long lastClick = pendingRecycleConfirm.get(player.getUniqueId());
                if (lastClick == null || now - lastClick > 5000L) {
                    pendingRecycleConfirm.put(player.getUniqueId(), now);
                    messages.send(player, "golem.recycle-confirm");
                    player.playSound(player.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 0.8f, 0.8f);
                    return;
                }
                pendingRecycleConfirm.remove(player.getUniqueId());
                player.closeInventory();
                int infusedEssence = golem.getEssenceCount();
                CropType infusedCrop = golem.getCropType();
                long refunded = golemManager.recycleGolem(player, golem);
                if (refunded > 0) {
                    shardManager.addShards(player.getUniqueId(), refunded);
                }
                if (infusedEssence > 0 && !golem.isSupport()) {
                    int remaining = infusedEssence;
                    while (remaining > 0) {
                        int stack = Math.min(64, remaining);
                        var leftover = player.getInventory().addItem(seedManager.createSeed(infusedCrop, stack));
                        for (ItemStack rem : leftover.values()) {
                            player.getWorld().dropItemNaturally(player.getLocation(), rem);
                        }
                        remaining -= stack;
                    }
                }
                if (refunded > 0) {
                    messages.send(player, "golem.recycle-success-refund", Map.of("shards", String.valueOf(refunded)));
                } else {
                    messages.send(player, "golem.recycle-success");
                }
                player.playSound(player.getLocation(), Sound.BLOCK_ANVIL_USE, 0.7f, 1.2f);
                return;
            }
            pendingRecycleConfirm.remove(player.getUniqueId());
            player.closeInventory();
            golemManager.pickupGolem(player, golem);
            messages.send(player, "golem.picked-up");
            return;
        }

        if (slot == SLOT_OPEN_BUFFER) {
            if (golem.isSupport()) return;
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
        int unlockedSlots = Math.min(FULL_BUF_SLOTS, chestManager.getBufferMaxItems(golem) / 64);
        if (slotIndex < 0 || slotIndex >= unlockedSlots) return;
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

    private void applyUpgradeRescan(GolemData golem, UpgradeTree.Path path) {
        switch (path) {
            case B -> golemManager.updateRadiusAndRescan(golem);
            case C -> golemManager.updateLogisticsAndRescan(golem);
            case A -> {
                golemManager.revalidateIfStale(golem);
                if (golem.isSupport()) {
                    golemManager.rescanNeighbors(golem);
                }
            }
        }
    }

    private void tryNormalUpgrade(Player player, GolemData golem, UpgradeTree.Path path) {
        if ((golem.isSupport() && path == UpgradeTree.Path.C)
                || !UpgradeTree.canUpgradeNormal(golem.getPathA(), golem.getPathB(), golem.getPathC(), path)) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        int cur = golem.getBaseLevel(path);
        int cropCost = UpgradeTree.cropCostForNextLevel(cur);
        long shardCost = UpgradeTree.shardCostForNextLevel(cur);
        String cropLabel = golem.isSupport() ? "Any Crop" : TextUtil.formatCropName(golem.getCropType());
        int depositedSoFar = golem.getUpgradeProgress(path);
        int remainingNeeded = Math.max(0, cropCost - depositedSoFar);

        if (remainingNeeded > 0) {
            int taken = consumeUpToCrops(player, golem, remainingNeeded);
            if (taken > 0) {
                golem.addUpgradeProgress(path, taken);
                depositedSoFar = golem.getUpgradeProgress(path);
                golemManager.persist(golem);
                if (depositedSoFar < cropCost) {
                    player.playSound(player.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 0.7f, 1.2f);
                    messages.send(player, "golem.deposit-progress", Map.of(
                            "added", String.format("%,d", taken),
                            "crop", cropLabel,
                            "deposited", String.format("%,d", depositedSoFar),
                            "cost", String.format("%,d", cropCost)
                    ));
                    open(player, golem);
                    return;
                }
            } else {
                messages.send(player, "golem.upgrade-need-crops", Map.of(
                        "cost", String.format("%,d", remainingNeeded),
                        "crop", cropLabel,
                        "track", UpgradeTree.trackTitle(path)
                ));
                player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
                return;
            }
        }

        if (shardCost > 0 && shardManager.getShards(player.getUniqueId()) < shardCost) {
            messages.send(player, "golem.upgrade-need-shards", Map.of("cost", String.valueOf(shardCost)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            open(player, golem);
            return;
        }

        if (shardCost > 0) {
            shardManager.spendShards(player.getUniqueId(), shardCost);
        }

        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        golem.setUpgradeProgress(path, 0);
        golem.setBaseLevel(path, cur + 1);
        applyUpgradeRescan(golem, path);
        player.playSound(player.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.8f, 1.2f);
        String unlockedName = resolveTrackInfo(path, cur + 1).name();
        messages.send(player, "golem.upgrade-success", Map.of("upgrade", unlockedName));
        open(player, golem);
    }

    private void tryOverclock(Player player, GolemData golem, UpgradeTree.Path path) {
        if (golem.isSupport() && path == UpgradeTree.Path.C) {
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.6f, 1.0f);
            return;
        }
        if (!UpgradeTree.isMaxedBase(golem.getPathA(), golem.getPathB(), golem.getPathC())) {
            messages.send(player, "golem.oc-locked");
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }

        int totalOc = golem.getTotalOverclocks();
        long cost = UpgradeTree.overclockShardCost(totalOc);
        if (!golem.isSupport() && !hasEssence(player, golem.getCropType())) {
            messages.send(player, "golem.oc-need-essence", Map.of(
                    "crop", TextUtil.formatCropName(golem.getCropType())
            ));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        if (!shardManager.spendShards(player.getUniqueId(), cost)) {
            messages.send(player, "golem.oc-need-shards", Map.of("cost", String.valueOf(cost)));
            player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 0.7f, 1.0f);
            return;
        }
        if (!golem.isSupport()) {
            consumeOneEssence(player, golem.getCropType());
        }

        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        double chance = UpgradeTree.overclockSuccessChance(totalOc);
        boolean success = ThreadLocalRandom.current().nextDouble() < chance;

        if (success) {
            golem.setOcLevel(path, golem.getOcLevel(path) + 1);
            applyUpgradeRescan(golem, path);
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
            applyUpgradeRescan(golem, path);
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

    private boolean hasEssence(Player player, CropType cropType) {
        for (ItemStack item : player.getInventory().getContents()) {
            if (item != null && seedManager.getSeedCrop(item).map(c -> c == cropType).orElse(false)) {
                return true;
            }
        }
        return false;
    }

    private void consumeOneEssence(Player player, CropType cropType) {
        ItemStack[] contents = player.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            ItemStack item = contents[i];
            if (item != null && seedManager.getSeedCrop(item).map(c -> c == cropType).orElse(false)) {
                item.setAmount(item.getAmount() - 1);
                if (item.getAmount() <= 0) contents[i] = null;
                player.getInventory().setContents(contents);
                return;
            }
        }
    }

    private boolean isEligiblePlainCrop(ItemStack item, Material mat) {
        return item != null
                && item.getType() == mat
                && !chestManager.isCondensedCrop(item)
                && !seedManager.isCustomSeed(item)
                && !golemManager.isGolemItem(item);
    }

    private static Material compactBlockFor(CropType cropType) {
        return switch (cropType) {
            case WHEAT -> Material.HAY_BLOCK;
            case BAMBOO -> Material.BAMBOO_BLOCK;
            case MELON -> Material.MELON;
            default -> null;
        };
    }

    private int countCrops(Player player, GolemData golem) {
        if (golem.isSupport()) {
            int total = 0;
            for (CropType ct : CropType.values()) {
                total += countCrops(player, ct);
            }
            return total;
        }
        return countCrops(player, golem.getCropType());
    }

    private int consumeUpToCrops(Player player, GolemData golem, int maxNeeded) {
        if (golem.isSupport()) {
            int remaining = maxNeeded;
            int taken = 0;
            for (CropType ct : CropType.values()) {
                if (remaining <= 0) break;
                int got = consumeUpToCrops(player, ct, remaining);
                taken += got;
                remaining -= got;
            }
            return taken;
        }
        return consumeUpToCrops(player, golem.getCropType(), maxNeeded);
    }

    private int countCrops(Player player, CropType cropType) {
        int total = 0;
        Material dropMat = cropType.getDropMaterial();
        Material compactBlock = compactBlockFor(cropType);
        for (ItemStack item : player.getInventory().getContents()) {
            if (item == null) continue;
            if (isEligiblePlainCrop(item, dropMat)) {
                total += item.getAmount();
            } else if (compactBlock != null && item.getType() == compactBlock && !item.hasItemMeta()) {
                total += item.getAmount() * 9;
            } else if (item.getType() == dropMat && chestManager.isCondensedCrop(item)) {
                total += item.getAmount() * 64;
            }
        }
        return total;
    }

    /**
     * Consumes up to {@code maxNeeded} raw-equivalent crops from the player's inventory,
     * accepting plain crops (1x), Hay Bales (9x for Wheat), and Condensed Crops (64x).
     */
    private int consumeUpToCrops(Player player, CropType cropType, int maxNeeded) {
        int remaining = maxNeeded;
        int takenTotal = 0;
        Material dropMat = cropType.getDropMaterial();
        ItemStack[] contents = player.getInventory().getContents();

        // 1. Plain raw crops (1x)
        for (int i = 0; i < contents.length && remaining > 0; i++) {
            ItemStack item = contents[i];
            if (isEligiblePlainCrop(item, dropMat)) {
                int take = Math.min(remaining, item.getAmount());
                item.setAmount(item.getAmount() - take);
                if (item.getAmount() <= 0) contents[i] = null;
                remaining -= take;
                takenTotal += take;
            }
        }
        // 2. Vanilla 9x compact blocks (Hay Bale / Bamboo Block / Melon Block)
        Material compactBlock = compactBlockFor(cropType);
        if (compactBlock != null && remaining >= 9) {
            for (int i = 0; i < contents.length && remaining >= 9; i++) {
                ItemStack item = contents[i];
                if (item != null && item.getType() == compactBlock && !item.hasItemMeta()) {
                    int maxBlocks = remaining / 9;
                    int takeBlocks = Math.min(maxBlocks, item.getAmount());
                    item.setAmount(item.getAmount() - takeBlocks);
                    if (item.getAmount() <= 0) contents[i] = null;
                    remaining -= takeBlocks * 9;
                    takenTotal += takeBlocks * 9;
                }
            }
        }
        // 3. Condensed Crops (64x)
        if (remaining >= 64) {
            for (int i = 0; i < contents.length && remaining >= 64; i++) {
                ItemStack item = contents[i];
                if (item != null && item.getType() == dropMat && chestManager.isCondensedCrop(item)) {
                    int maxCond = remaining / 64;
                    int takeCond = Math.min(maxCond, item.getAmount());
                    item.setAmount(item.getAmount() - takeCond);
                    if (item.getAmount() <= 0) contents[i] = null;
                    remaining -= takeCond * 64;
                    takenTotal += takeCond * 64;
                }
            }
        }

        player.getInventory().setContents(contents);
        return takenTotal;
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
