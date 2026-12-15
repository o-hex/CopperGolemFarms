package dev.hex.coppergolems.entity;

import dev.hex.coppergolems.item.ItemTemplateManager;
import dev.hex.coppergolems.math.UpgradeTree;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.spatial.PlotScanner;
import dev.hex.coppergolems.spatial.SpatialIndex;
import dev.hex.coppergolems.storage.ChestManager;
import dev.hex.coppergolems.storage.GolemRepository;
import dev.hex.coppergolems.util.MessageManager;
import dev.hex.coppergolems.util.TextUtil;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.data.Ageable;
import org.bukkit.block.data.Directional;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;
import org.bukkit.entity.CopperGolem;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.sql.SQLException;
import java.util.*;
import java.util.function.Consumer;

public final class GolemManager {
    private static final BlockFace[] ADJACENT_FACES = {
            BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST
    };

    private final Plugin plugin;
    private final GolemRepository repository;
    private final SpatialIndex spatialIndex;
    private final PlotScanner plotScanner;
    private final ChestManager chestManager;
    private final ItemTemplateManager itemTemplates;
    private final MessageManager messages;
    private final Map<UUID, GolemData> golemsById;
    private final Map<UUID, UUID> entityToGolem = new HashMap<>();
    private final Map<UUID, UUID> golemToDisplay = new HashMap<>();

    private final NamespacedKey keyItemGolem;
    private final NamespacedKey keyItemRole;
    private final NamespacedKey keyItemCrop;
    private final NamespacedKey keyItemPathA;
    private final NamespacedKey keyItemPathB;
    private final NamespacedKey keyItemPathC;
    private final NamespacedKey keyItemOcA;
    private final NamespacedKey keyItemOcB;
    private final NamespacedKey keyItemOcC;
    private final NamespacedKey keyItemBuffer;
    private final NamespacedKey keyItemEssence;
    private final NamespacedKey keyEntityGolemId;
    private final NamespacedKey keyDisplayGolemId;

    private volatile int defaultRadius;
    private volatile int verticalRadius;
    private volatile int maxGolemsPerPlayer = 20;
    private final Random random = new Random();
    private BukkitTask visualTask;
    private BukkitTask ambientParticleTask;
    private Consumer<UUID> onPickupCleanup;

    public GolemManager(
            Plugin plugin,
            GolemRepository repository,
            SpatialIndex spatialIndex,
            PlotScanner plotScanner,
            ChestManager chestManager,
            ItemTemplateManager itemTemplates,
            MessageManager messages,
            Map<UUID, GolemData> golemsById,
            int defaultRadius,
            int verticalRadius
    ) {
        this.plugin = plugin;
        this.repository = repository;
        this.spatialIndex = spatialIndex;
        this.plotScanner = plotScanner;
        this.chestManager = chestManager;
        this.itemTemplates = itemTemplates;
        this.messages = messages;
        this.golemsById = golemsById;
        this.defaultRadius = defaultRadius;
        this.verticalRadius = verticalRadius;

        this.keyItemGolem = new NamespacedKey(plugin, "copper_golem_item");
        this.keyItemRole = new NamespacedKey(plugin, "golem_role");
        this.keyItemCrop = new NamespacedKey(plugin, "golem_crop");
        this.keyItemPathA = new NamespacedKey(plugin, "golem_path_a");
        this.keyItemPathB = new NamespacedKey(plugin, "golem_path_b");
        this.keyItemPathC = new NamespacedKey(plugin, "golem_path_c");
        this.keyItemOcA = new NamespacedKey(plugin, "golem_oc_a");
        this.keyItemOcB = new NamespacedKey(plugin, "golem_oc_b");
        this.keyItemOcC = new NamespacedKey(plugin, "golem_oc_c");
        this.keyItemBuffer = new NamespacedKey(plugin, "golem_buffer");
        this.keyItemEssence = new NamespacedKey(plugin, "golem_essence");
        this.keyEntityGolemId = new NamespacedKey(plugin, "golem_id");
        this.keyDisplayGolemId = new NamespacedKey(plugin, "golem_display_id");
    }

    public void setOnPickupCleanup(Consumer<UUID> onPickupCleanup) {
        this.onPickupCleanup = onPickupCleanup;
    }

    public void updateSettings(int defaultRadius, int verticalRadius) {
        this.defaultRadius = defaultRadius;
        this.verticalRadius = verticalRadius;
        long now = System.currentTimeMillis();
        List<GolemData> snapshot = new ArrayList<>(golemsById.values());
        for (GolemData g : snapshot) {
            chestManager.flushToChest(g, now, false);
            g.setRadius(UpgradeTree.workRadius(defaultRadius, g.getEffectiveB()));
            spatialIndex.index(g);
        }
        for (GolemData g : snapshot) {
            plotScanner.scanNow(g);
            persist(g);
        }
    }

    public boolean hasGolemAt(Location loc) {
        if (loc == null || loc.getWorld() == null) return false;
        String worldName = loc.getWorld().getName();
        int bx = loc.getBlockX();
        int by = loc.getBlockY();
        int bz = loc.getBlockZ();
        for (UUID id : spatialIndex.getCandidatesAtBlock(worldName, bx, bz)) {
            GolemData g = golemsById.get(id);
            if (g != null && g.getX() == bx && g.getY() == by && g.getZ() == bz) {
                return true;
            }
        }
        return false;
    }

    public void onChunkLoad(Chunk chunk) {
        String worldName = chunk.getWorld().getName();
        int cx = chunk.getX();
        int cz = chunk.getZ();
        for (UUID id : spatialIndex.getCandidatesAtChunk(worldName, cx, cz)) {
            GolemData g = golemsById.get(id);
            if (g != null && (g.getX() >> 4) == cx && (g.getZ() >> 4) == cz) {
                ensureEntitySpawned(g);
            }
        }
    }

    public void loadAll() {
        try {
            List<GolemData> loaded = repository.loadAll();
            // Pass 1: register all golems & existing chest ownership before auto-linking
            for (GolemData g : loaded) {
                golemsById.put(g.getId(), g);
                spatialIndex.index(g);
                World world = Bukkit.getWorld(g.getWorldName());
                if (world != null && !g.isSupport()) {
                    for (GolemData.ChestPos pos : new ArrayList<>(g.getLinkedChests())) {
                        Block chestBlock = world.getBlockAt(pos.x(), pos.y(), pos.z());
                        if (!isValidStorageBlock(chestBlock)) {
                            g.removeLinkedChest(pos.x(), pos.y(), pos.z());
                        }
                    }
                }
                chestManager.registerChestLink(g);
            }
            // Pass 2: auto-link unassigned chests, flush offline production, scan & spawn entities
            long now = System.currentTimeMillis();
            for (GolemData g : loaded) {
                World world = Bukkit.getWorld(g.getWorldName());
                if (world != null) {
                    if (!g.isSupport()) {
                        autoLinkAdjacentChest(g);
                        chestManager.registerChestLink(g);
                        if (g.getLastFlushedMillis() > 0L) {
                            chestManager.flushToChest(g, now, false);
                        } else {
                            g.setLastFlushedMillis(now);
                        }
                    }
                    plotScanner.scanNow(g);
                    if (world.isChunkLoaded(g.getX() >> 4, g.getZ() >> 4)) {
                        ensureEntitySpawned(g);
                    }
                }
                persist(g);
            }
            repository.flushPendingSync();
            plugin.getLogger().info("Loaded & self-healed " + loaded.size() + " Copper Golems.");
        } catch (SQLException e) {
            plugin.getLogger().severe("Failed to load Copper Golems: " + e.getMessage());
        }
    }

    public GolemData getGolemById(UUID id) {
        return golemsById.get(id);
    }

    public ItemStack createGolemItem(GolemData.Role role, CropType crop, int pathA, int pathB, int pathC, int ocA, int ocB, int ocC, int savedBuffer) {
        String niceCrop = role == GolemData.Role.SUPPORT ? "Support" : TextUtil.formatCropName(crop);
        String pathLabel = (pathA + ocA) + "-" + (pathB + ocB) + "-" + (pathC + ocC);
        ItemStack item = itemTemplates.buildItem(
                ItemTemplateManager.ID_GOLEM,
                Material.COPPER_BLOCK,
                1,
                Map.of(
                        "crop", niceCrop,
                        "tier", pathLabel,
                        "buffer", String.valueOf(Math.max(0, savedBuffer))
                )
        );
        ItemMeta meta = item.getItemMeta();
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        pdc.set(keyItemGolem, PersistentDataType.BYTE, (byte) 1);
        pdc.set(keyItemRole, PersistentDataType.STRING, role.name());
        pdc.set(keyItemCrop, PersistentDataType.STRING, crop.name());
        pdc.set(keyItemPathA, PersistentDataType.INTEGER, Math.max(0, pathA));
        pdc.set(keyItemPathB, PersistentDataType.INTEGER, Math.max(0, pathB));
        pdc.set(keyItemPathC, PersistentDataType.INTEGER, Math.max(0, pathC));
        pdc.set(keyItemOcA, PersistentDataType.INTEGER, Math.max(0, ocA));
        pdc.set(keyItemOcB, PersistentDataType.INTEGER, Math.max(0, ocB));
        pdc.set(keyItemOcC, PersistentDataType.INTEGER, Math.max(0, ocC));
        pdc.set(keyItemBuffer, PersistentDataType.INTEGER, Math.max(0, savedBuffer));
        pdc.set(keyItemEssence, PersistentDataType.INTEGER, 0);
        item.setItemMeta(meta);
        return item;
    }

    public ItemStack createGolemItem(CropType crop) {
        return createGolemItem(GolemData.Role.HARVESTER, crop, 0, 0, 0, 0, 0, 0, 0);
    }

    public ItemStack createSupportGolemItem() {
        return createGolemItem(GolemData.Role.SUPPORT, CropType.WHEAT, 0, 0, 0, 0, 0, 0, 0);
    }

    public boolean isGolemItem(ItemStack item) {
        if (item == null || !item.hasItemMeta()) return false;
        return item.getItemMeta().getPersistentDataContainer().has(keyItemGolem, PersistentDataType.BYTE);
    }

    public GolemData placeGolem(Player player, Location blockLoc, ItemStack item) {
        PersistentDataContainer pdc = item.getItemMeta().getPersistentDataContainer();
        String roleRaw = pdc.getOrDefault(keyItemRole, PersistentDataType.STRING, GolemData.Role.HARVESTER.name());
        GolemData.Role role = "SUPPORT".equalsIgnoreCase(roleRaw) ? GolemData.Role.SUPPORT : GolemData.Role.HARVESTER;
        CropType crop = CropType.fromString(pdc.get(keyItemCrop, PersistentDataType.STRING)).orElse(CropType.WHEAT);
        int pathA = pdc.getOrDefault(keyItemPathA, PersistentDataType.INTEGER, 0);
        int pathB = pdc.getOrDefault(keyItemPathB, PersistentDataType.INTEGER, 0);
        int pathC = pdc.getOrDefault(keyItemPathC, PersistentDataType.INTEGER, 0);
        int ocA = pdc.getOrDefault(keyItemOcA, PersistentDataType.INTEGER, 0);
        int ocB = pdc.getOrDefault(keyItemOcB, PersistentDataType.INTEGER, 0);
        int ocC = pdc.getOrDefault(keyItemOcC, PersistentDataType.INTEGER, 0);
        int buffer = pdc.getOrDefault(keyItemBuffer, PersistentDataType.INTEGER, 0);
        int essence = pdc.getOrDefault(keyItemEssence, PersistentDataType.INTEGER, 0);
        int computedRadius = UpgradeTree.workRadius(defaultRadius, pathB + ocB);

        UUID id = UUID.randomUUID();
        GolemData golem = new GolemData(
                id,
                player.getUniqueId(),
                blockLoc.getWorld().getName(),
                blockLoc.getBlockX(),
                blockLoc.getBlockY(),
                blockLoc.getBlockZ(),
                crop,
                pathA, pathB, pathC,
                ocA, ocB, ocC,
                computedRadius,
                null, null, null,
                0,
                0.0,
                System.currentTimeMillis(),
                0.0,
                buffer,
                null
        );

        golem.setRole(role);
        golem.setEssenceCount(essence);

        // Auto-link an adjacent Copper Chest if Harvester
        if (!golem.isSupport()) {
            autoLinkAdjacentChest(golem);
        }

        golemsById.put(id, golem);
        spatialIndex.index(golem);
        chestManager.registerChestLink(golem);
        plotScanner.scanNow(golem);
        ensureEntitySpawned(golem);
        persist(golem);
        rescanNeighbors(golem);
        return golem;
    }

    public void pickupGolem(Player player, GolemData golem) {
        if (golemsById.remove(golem.getId()) == null) {
            return;
        }
        if (onPickupCleanup != null) {
            onPickupCleanup.accept(golem.getId());
        }
        plotScanner.cancelPendingScan(golem.getId());
        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        chestManager.unregisterChestLink(golem);
        spatialIndex.remove(golem);

        if (golem.getEntityUuid() != null) {
            entityToGolem.remove(golem.getEntityUuid());
            Entity ent = Bukkit.getEntity(golem.getEntityUuid());
            if (ent != null) {
                ent.remove();
            }
        }
        removeDisplay(golem.getId());

        repository.deleteAsync(golem.getId());

        ItemStack drop = createGolemItem(
                golem.getRole(),
                golem.getCropType(),
                golem.getPathA(), golem.getPathB(), golem.getPathC(),
                golem.getOcA(), golem.getOcB(), golem.getOcC(),
                golem.getInternalBufferCount()
        );
        if (golem.getEssenceCount() > 0 && drop.hasItemMeta()) {
            ItemMeta meta = drop.getItemMeta();
            meta.getPersistentDataContainer().set(keyItemEssence, PersistentDataType.INTEGER, golem.getEssenceCount());
            drop.setItemMeta(meta);
        }
        rescanNeighbors(golem);
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(drop);
        for (ItemStack rem : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rem);
        }
    }

    /**
     * Recycles a placed Golem: removes it, returns a fresh 0-0-0 Golem item,
     * and returns 75% of the Shards spent on its base T4/T5 upgrades.
     */
    public long recycleGolem(Player player, GolemData golem) {
        if (!golemsById.remove(golem.getId(), golem)) {
            return 0L;
        }
        plotScanner.cancelPendingScan(golem.getId());
        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        chestManager.unregisterChestLink(golem);
        spatialIndex.remove(golem);

        if (golem.getEntityUuid() != null) {
            entityToGolem.remove(golem.getEntityUuid());
            Entity ent = Bukkit.getEntity(golem.getEntityUuid());
            if (ent != null) {
                ent.remove();
            }
        }
        removeDisplay(golem.getId());
        repository.deleteAsync(golem.getId());

        long spentShards = 0L;
        for (UpgradeTree.Path p : UpgradeTree.Path.values()) {
            int lvl = golem.getBaseLevel(p);
            for (int t = 0; t < lvl; t++) {
                spentShards += UpgradeTree.shardCostForNextLevel(t);
            }
        }
        long refundShards = (spentShards * 75L) / 100L;

        ItemStack fresh = createGolemItem(
                golem.getRole(),
                golem.getCropType(),
                0, 0, 0,
                0, 0, 0,
                golem.getInternalBufferCount()
        );
        rescanNeighbors(golem);
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(fresh);
        for (ItemStack rem : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rem);
        }
        return refundShards;
    }

    public void updateRadiusAndRescan(GolemData golem) {
        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        spatialIndex.remove(golem);
        golem.setRadius(UpgradeTree.workRadius(defaultRadius, golem.getEffectiveB()));
        spatialIndex.index(golem);
        plotScanner.scanNow(golem);
        persist(golem);
        rescanNeighbors(golem);
    }

    public void updateLogisticsAndRescan(GolemData golem) {
        chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        spatialIndex.index(golem);
        autoLinkAdjacentChest(golem);
        chestManager.registerChestLink(golem);
        plotScanner.scanNow(golem);
        persist(golem);
    }

    public void rescanNeighbors(GolemData changed) {
        long now = System.currentTimeMillis();
        int searchPad = Math.max(changed.getRadius(), spatialIndex.getMaxIndexedRadius()) + changed.getRadius() + 2;
        Set<UUID> candidates = spatialIndex.getCandidatesInBox(
                changed.getWorldName(),
                changed.getX() - searchPad,
                changed.getX() + searchPad,
                changed.getZ() - searchPad,
                changed.getZ() + searchPad
        );
        for (UUID otherId : candidates) {
            if (otherId.equals(changed.getId())) {
                continue;
            }
            GolemData other = golemsById.get(otherId);
            if (other == null || !other.getWorldName().equals(changed.getWorldName())) {
                continue;
            }
            int maxDist = changed.getRadius() + other.getRadius() + 2;
            if (Math.abs(other.getX() - changed.getX()) <= maxDist
                    && Math.abs(other.getZ() - changed.getZ()) <= maxDist) {
                if (!other.isSupport()) {
                    chestManager.flushToChest(other, now, false);
                }
                plotScanner.scanNow(other);
                persist(other);
            }
        }
    }

    /**
     * Draws a crisp 10-second particle border around a Golem's exact work/aura radius for the player.
     */
    public void showRadiusPreview(Player player, GolemData golem) {
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return;
        Particle particle = golem.isSupport() ? Particle.ELECTRIC_SPARK : Particle.WAX_ON;
        int r = golem.getRadius();
        double y = golem.getY() + 0.35;
        int minX = golem.getX() - r;
        int maxX = golem.getX() + r + 1;
        int minZ = golem.getZ() - r;
        int maxZ = golem.getZ() + r + 1;

        for (int pulse = 0; pulse < 10; pulse++) {
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!player.isOnline() || !player.getWorld().equals(world) || !golemsById.containsKey(golem.getId())) return;
                for (int x = minX; x <= maxX; x++) {
                    player.spawnParticle(particle, x, y, minZ, 1, 0, 0, 0, 0);
                    player.spawnParticle(particle, x, y, maxZ, 1, 0, 0, 0, 0);
                }
                for (int z = minZ; z <= maxZ; z++) {
                    player.spawnParticle(particle, minX, y, z, 1, 0, 0, 0, 0);
                    player.spawnParticle(particle, maxX, y, z, 1, 0, 0, 0, 0);
                }
            }, pulse * 20L);
        }
    }

    private static boolean isValidStorageBlock(Block block) {
        String name = block.getType().name();
        return name.endsWith("COPPER_CHEST");
    }

    private boolean canLinkChestToGolem(Block block, GolemData self) {
        if (!isValidStorageBlock(block)) return false;
        Optional<GolemData> owner = chestManager.getGolemForChest(block);
        if (owner.isPresent()) {
            return false;
        }
        if (block.getState() instanceof Chest chest && chest.getInventory().getHolder() instanceof DoubleChest dc) {
            if (dc.getLeftSide() instanceof Chest left) {
                Optional<GolemData> leftOwner = chestManager.getGolemForChest(left.getBlock());
                if (leftOwner.isPresent() && !leftOwner.get().getId().equals(self.getId())) {
                    return false;
                }
            }
            if (dc.getRightSide() instanceof Chest right) {
                Optional<GolemData> rightOwner = chestManager.getGolemForChest(right.getBlock());
                if (rightOwner.isPresent() && !rightOwner.get().getId().equals(self.getId())) {
                    return false;
                }
            }
        }
        return true;
    }

    public void autoLinkAdjacentChest(GolemData golem) {
        if (golem.isSupport()) return;
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return;
        int hr = UpgradeTree.chestHorizontalRange(golem.getEffectiveC());
        int vy = UpgradeTree.chestVerticalRange(golem.getEffectiveC());
        for (int dy = -vy; dy <= vy; dy++) {
            for (int dx = -hr; dx <= hr; dx++) {
                for (int dz = -hr; dz <= hr; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    if (golem.getLinkedChests().size() >= 16) return;
                    Block rel = world.getBlockAt(golem.getX() + dx, golem.getY() + dy, golem.getZ() + dz);
                    if (canLinkChestToGolem(rel, golem)) {
                        golem.addLinkedChest(rel.getX(), rel.getY(), rel.getZ());
                    }
                }
            }
        }
    }

    public void onBlockChanged(Block block, boolean isPlacement) {
        String world = block.getWorld().getName();
        Set<UUID> candidates = spatialIndex.getCandidatesAtBlock(world, block.getX(), block.getZ());
        if (candidates.isEmpty()) {
            return;
        }
        for (UUID id : candidates) {
            GolemData golem = golemsById.get(id);
            if (golem == null) continue;
            int chestHr = UpgradeTree.chestHorizontalRange(golem.getEffectiveC());
            int chestVy = UpgradeTree.chestVerticalRange(golem.getEffectiveC());
            // Multi-chest auto-link: scales horizontally (±2..±7) and vertically (±1..±4) with Logistics
            if (isPlacement && !golem.isSupport() && golem.getLinkedChests().size() < 16
                    && Math.abs(block.getX() - golem.getX()) <= chestHr
                    && Math.abs(block.getZ() - golem.getZ()) <= chestHr
                    && Math.abs(block.getY() - golem.getY()) <= chestVy
                    && canLinkChestToGolem(block, golem)) {
                golem.addLinkedChest(block.getX(), block.getY(), block.getZ());
                chestManager.registerChestLink(golem);
                persist(golem);
            }
            if (!golem.isSupport()) {
                int cropVy = Math.max(verticalRadius, UpgradeTree.cropVerticalRange(golem.getEffectiveB()));
                boolean inCropBox = golem.containsBlock(world, block.getX(), block.getY(), block.getZ(), cropVy)
                        || (!isPlacement && golem.containsBlock(world, block.getX(), block.getY() + 1, block.getZ(), cropVy));
                if (inCropBox) {
                    plotScanner.scheduleDebouncedScan(golem, this::persist);
                }
            }
        }
    }

    public Optional<GolemData> getGolemByEntity(Entity entity) {
        UUID id = entityToGolem.get(entity.getUniqueId());
        if (id == null) {
            String raw = entity.getPersistentDataContainer().get(keyEntityGolemId, PersistentDataType.STRING);
            if (raw != null) {
                try {
                    id = UUID.fromString(raw);
                    entityToGolem.put(entity.getUniqueId(), id);
                } catch (IllegalArgumentException ignored) {}
            }
        }
        return id != null ? Optional.ofNullable(golemsById.get(id)) : Optional.empty();
    }

    public boolean isGolemEntity(Entity entity) {
        return getGolemByEntity(entity).isPresent();
    }

    public boolean isInsideAnyHarvesterPlot(Block block) {
        String worldName = block.getWorld().getName();
        int bx = block.getX();
        int by = block.getY();
        int bz = block.getZ();
        for (UUID id : spatialIndex.getCandidatesAtBlock(worldName, bx, bz)) {
            GolemData g = golemsById.get(id);
            if (g == null || g.isSupport()) continue;
            int vy = Math.max(verticalRadius, UpgradeTree.cropVerticalRange(g.getEffectiveB())) + 2;
            if (g.containsBlock(worldName, bx, by, bz, vy)) {
                return true;
            }
        }
        return false;
    }

    public void setMaxGolemsPerPlayer(int max) {
        this.maxGolemsPerPlayer = Math.max(1, max);
    }

    public int getMaxGolemsPerPlayer() {
        return maxGolemsPerPlayer;
    }

    public int getTilesPerEssence() {
        return plotScanner.getTilesPerEssence();
    }

    public int countOwnedGolems(UUID ownerUuid) {
        int count = 0;
        for (GolemData g : golemsById.values()) {
            if (ownerUuid.equals(g.getOwnerUuid())) {
                count++;
            }
        }
        return count;
    }

    /**
     * Nurtures immature Bamboo saplings (BAMBOO_SAPLING -> BAMBOO) and unattached Melon/Pumpkin stems
     * (ages stem +1) so newly planted plots visibly come alive instead of sitting idle.
     */
    private boolean tryNurtureSproutOrStem(GolemData golem, Entity entity, World world) {
        Material sproutMat = switch (golem.getCropType()) {
            case BAMBOO -> Material.BAMBOO_SAPLING;
            case MELON -> Material.MELON_STEM;
            case PUMPKIN -> Material.PUMPKIN_STEM;
            default -> null;
        };
        if (sproutMat == null) return false;

        int r = golem.getRadius();
        int vy = Math.max(verticalRadius, UpgradeTree.cropVerticalRange(golem.getEffectiveB()));
        for (int attempt = 0; attempt < 8; attempt++) {
            int bx = golem.getX() + random.nextInt(r * 2 + 1) - r;
            int bz = golem.getZ() + random.nextInt(r * 2 + 1) - r;
            int by = golem.getY() + random.nextInt(vy * 2 + 1) - vy;
            Block target = world.getBlockAt(bx, by, bz);
            if (target.getType() != sproutMat) continue;

            Location center = target.getLocation().add(0.5, 0.5, 0.5);
            faceTarget(entity, center, true);
            if (entity instanceof CopperGolem cg) {
                cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                if (cg.getEquipment() != null) {
                    cg.getEquipment().setItemInMainHand(new ItemStack(Material.BONE_MEAL));
                }
            }
            if (sproutMat == Material.BAMBOO_SAPLING) {
                target.setType(Material.BAMBOO, false);
                onBlockChanged(target, false);
            } else if (target.getBlockData() instanceof Ageable ageable && ageable.getAge() < ageable.getMaximumAge()) {
                ageable.setAge(ageable.getAge() + 1);
                target.setBlockData(ageable, false);
            }
            world.playSound(center, Sound.ITEM_BONE_MEAL_USE, 0.35f, 1.1f);
            world.spawnParticle(Particle.HAPPY_VILLAGER, center, 8, 0.3, 0.25, 0.3, 0.05);
            return true;
        }
        return false;
    }

    public void persist(GolemData golem) {
        updateDisplay(golem);
        repository.saveAsync(golem);
    }

    private static Map<String, Set<Long>> collectActivePlayerChunks() {
        Collection<? extends Player> players = Bukkit.getOnlinePlayers();
        if (players.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, Set<Long>> map = new HashMap<>();
        for (Player p : players) {
            Location loc = p.getLocation();
            int pcx = loc.getBlockX() >> 4;
            int pcz = loc.getBlockZ() >> 4;
            Set<Long> chunks = map.computeIfAbsent(p.getWorld().getName(), k -> new HashSet<>());
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    chunks.add(SpatialIndex.chunkKey(pcx + dx, pcz + dz));
                }
            }
        }
        return map;
    }

    private static boolean hasPlayerWithin16Blocks(World world, double gx, double gy, double gz) {
        for (Player p : world.getPlayers()) {
            Location pl = p.getLocation();
            double dx = pl.getX() - gx;
            double dy = pl.getY() - gy;
            double dz = pl.getZ() - gz;
            if ((dx * dx + dy * dy + dz * dz) <= 256.0) {
                return true;
            }
        }
        return false;
    }

    public void startVisualLoop() {
        // Lightweight 0.5-second continuous ambient particle loop for nearby players
        ambientParticleTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Map<String, Set<Long>> activeChunks = collectActivePlayerChunks();
            if (activeChunks.isEmpty()) return;

            for (GolemData golem : golemsById.values()) {
                if (golem.getEntityUuid() == null) continue;
                Set<Long> worldChunks = activeChunks.get(golem.getWorldName());
                if (worldChunks == null || !worldChunks.contains(SpatialIndex.chunkKey(golem.getX() >> 4, golem.getZ() >> 4))) {
                    continue;
                }
                World world = Bukkit.getWorld(golem.getWorldName());
                if (world == null || !world.isChunkLoaded(golem.getX() >> 4, golem.getZ() >> 4)) continue;

                boolean isOc = golem.getTotalOverclocks() > 0;
                boolean canBeFull = !golem.isSupport() && golem.getEffectiveC() < 5;
                if (!isOc && !canBeFull) continue;

                double gx = golem.getX() + 0.5;
                double gy = golem.getY();
                double gz = golem.getZ() + 0.5;
                if (!hasPlayerWithin16Blocks(world, gx, gy, gz)) continue;

                boolean isFull = canBeFull && chestManager.isStorageFull(golem);
                if (!isOc && !isFull) continue;

                Entity entity = Bukkit.getEntity(golem.getEntityUuid());
                if (entity == null || entity.isDead()) continue;

                Location golemLoc = entity.getLocation();
                if (isOc) {
                    int plumes = Math.min(3, golem.getTotalOverclocks());
                    world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, golemLoc.getX(), golemLoc.getY() + 1.05, golemLoc.getZ(), plumes, 0.04, 0.02, 0.04, 0.0);
                }
                if (isFull) {
                    world.spawnParticle(Particle.ANGRY_VILLAGER, golemLoc.getX(), golemLoc.getY() + 1.15, golemLoc.getZ(), 2, 0.22, 0.12, 0.22, 0);
                }
            }
        }, 10L, 10L);

        visualTask = Bukkit.getScheduler().runTaskTimer(plugin, () -> {
            Map<String, Set<Long>> activeChunks = collectActivePlayerChunks();
            if (activeChunks.isEmpty()) return;

            for (GolemData golem : new ArrayList<>(golemsById.values())) {
                Set<Long> worldChunks = activeChunks.get(golem.getWorldName());
                if (worldChunks == null || !worldChunks.contains(SpatialIndex.chunkKey(golem.getX() >> 4, golem.getZ() >> 4))) {
                    continue;
                }
                World world = Bukkit.getWorld(golem.getWorldName());
                if (world == null || !world.isChunkLoaded(golem.getX() >> 4, golem.getZ() >> 4)) continue;

                double gx = golem.getX() + 0.5;
                double gy = golem.getY();
                double gz = golem.getZ() + 0.5;
                if (!hasPlayerWithin16Blocks(world, gx, gy, gz)) continue;

                Location anchorLoc = new Location(world, gx, gy, gz);
                Entity entity = golem.getEntityUuid() != null ? Bukkit.getEntity(golem.getEntityUuid()) : null;
                if (entity == null || entity.isDead()) {
                    ensureEntitySpawned(golem);
                    persist(golem);
                    entity = golem.getEntityUuid() != null ? Bukkit.getEntity(golem.getEntityUuid()) : null;
                    if (entity == null || entity.isDead()) continue;
                } else if (entity.getLocation().distanceSquared(anchorLoc) > 0.25) {
                    entity.teleport(anchorLoc);
                }
                Location golemLoc = entity.getLocation();

                // Refresh hologram live for nearby players (computing storageFull once)
                if (!golem.isSupport()) {
                    chestManager.flushToChest(golem, System.currentTimeMillis(), false);
                }
                boolean storageFull = !golem.isSupport() && chestManager.isStorageFull(golem);
                updateDisplay(golem, storageFull);

                // Support Golems emit a gentle aura pulse instead of harvesting crops
                if (golem.isSupport()) {
                    world.spawnParticle(Particle.ELECTRIC_SPARK, golemLoc.getX(), golemLoc.getY() + 1.0, golemLoc.getZ(), 4, 0.25, 0.2, 0.25, 0.02);
                    continue;
                }

                // Idle visual cue when no valid crops (or nurture sprouts/stems for Bamboo, Melon, Pumpkin)
                if (golem.getValidTiles() <= 0) {
                    if (tryNurtureSproutOrStem(golem, entity, world)) {
                        continue;
                    }
                    world.spawnParticle(Particle.SMOKE, golemLoc.getX(), golemLoc.getY() + 1.0, golemLoc.getZ(), 3, 0.15, 0.1, 0.15, 0.01);
                    continue;
                }

                // Pause harvest animation when storage is full (ambient loop handles ANGRY_VILLAGER particles)
                if (storageFull) {
                    continue;
                }

                // Pick a random crop block in the plot and animate harvest/growth
                Material expected = golem.getCropType().getCropBlock();
                int r = golem.getRadius();
                int vy = Math.max(verticalRadius, UpgradeTree.cropVerticalRange(golem.getEffectiveB()));
                for (int attempt = 0; attempt < 6; attempt++) {
                    int bx = golem.getX() + random.nextInt(r * 2 + 1) - r;
                    int bz = golem.getZ() + random.nextInt(r * 2 + 1) - r;
                    int by = golem.getY() + random.nextInt(vy * 2 + 1) - vy;
                    Block target = world.getBlockAt(bx, by, bz);
                    if (target.getType() == expected) {
                        if (golem.getCropType().isStalkCrop() && target.getRelative(0, -1, 0).getType() == expected) {
                            continue; // Always target the base stalk block
                        }
                        boolean isAgeableCrop = golem.getCropType().isAgeableCrop() && target.getBlockData() instanceof Ageable;
                        Block visualBlock = target;
                        if (golem.getCropType().isAttachedStemCrop() && target.getBlockData() instanceof Directional dir) {
                            visualBlock = target.getRelative(dir.getFacing());
                        }
                        Location targetCenter = visualBlock.getLocation().add(0.5, 0.6, 0.5);
                        faceTarget(entity, targetCenter, true);

                        boolean isHarvest;
                        if (isAgeableCrop) {
                            Ageable ageable = (Ageable) target.getBlockData();
                            isHarvest = ageable.getAge() >= ageable.getMaximumAge();
                            if (entity instanceof CopperGolem cg) {
                                cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                                if (cg.getEquipment() != null) {
                                    Material held = isHarvest ? golem.getCropType().getDropMaterial() : Material.BONE_MEAL;
                                    cg.getEquipment().setItemInMainHand(new ItemStack(held));
                                }
                            }
                            if (isHarvest) {
                                var oldData = target.getBlockData();
                                ageable.setAge(0);
                                target.setBlockData(ageable, false);
                                world.playSound(targetCenter, Sound.BLOCK_CROP_BREAK, 0.45f, 1.1f);
                                world.spawnParticle(Particle.BLOCK, targetCenter, 12, 0.3, 0.25, 0.3, 0.1, oldData);
                                world.spawnParticle(Particle.SWEEP_ATTACK, targetCenter.clone().add(0, 0.15, 0), 1, 0, 0, 0, 0);
                            } else {
                                ageable.setAge(ageable.getAge() + 1);
                                target.setBlockData(ageable, false);
                                world.playSound(targetCenter, Sound.ITEM_BONE_MEAL_USE, 0.35f, 1.1f);
                                world.spawnParticle(Particle.HAPPY_VILLAGER, targetCenter, 8, 0.3, 0.25, 0.3, 0.05);
                            }
                        } else if (golem.getCropType().isStalkCrop()) {
                            Block above = target.getRelative(0, 1, 0);
                            if (above.getType() == expected) {
                                // Height >= 2: chop the top block (and any taller blocks above it)
                                isHarvest = true;
                                var oldData = above.getBlockData();
                                Location chopCenter = above.getLocation().add(0.5, 0.5, 0.5);
                                Block cursor = above;
                                while (cursor.getType() == expected) {
                                    cursor.setType(Material.AIR, false);
                                    cursor = cursor.getRelative(0, 1, 0);
                                }
                                if (entity instanceof CopperGolem cg) {
                                    cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                                    if (cg.getEquipment() != null) {
                                        cg.getEquipment().setItemInMainHand(new ItemStack(golem.getCropType().getDropMaterial()));
                                    }
                                }
                                world.playSound(chopCenter, Sound.BLOCK_CROP_BREAK, 0.45f, 1.1f);
                                world.spawnParticle(Particle.BLOCK, chopCenter, 12, 0.3, 0.25, 0.3, 0.1, oldData);
                                world.spawnParticle(Particle.SWEEP_ATTACK, chopCenter.clone().add(0, 0.15, 0), 1, 0, 0, 0, 0);
                            } else if (above.getType().isAir()) {
                                // Height 1 with room above: grow to height 2
                                isHarvest = false;
                                above.setType(expected, false);
                                Location growCenter = above.getLocation().add(0.5, 0.5, 0.5);
                                if (entity instanceof CopperGolem cg) {
                                    cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                                    if (cg.getEquipment() != null) {
                                        Material held = golem.getCropType().isBonemealable() ? Material.BONE_MEAL : golem.getCropType().getDropMaterial();
                                        cg.getEquipment().setItemInMainHand(new ItemStack(held));
                                    }
                                }
                                world.playSound(growCenter, Sound.ITEM_BONE_MEAL_USE, 0.35f, 1.1f);
                                world.spawnParticle(Particle.HAPPY_VILLAGER, growCenter, 8, 0.3, 0.25, 0.3, 0.05);
                            } else {
                                // Tight ceiling: fallback harvest particles on base block
                                isHarvest = true;
                                if (entity instanceof CopperGolem cg) {
                                    cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                                    if (cg.getEquipment() != null) {
                                        cg.getEquipment().setItemInMainHand(new ItemStack(golem.getCropType().getDropMaterial()));
                                    }
                                }
                                world.playSound(targetCenter, Sound.BLOCK_CROP_BREAK, 0.45f, 1.1f);
                                world.spawnParticle(Particle.BLOCK, targetCenter, 12, 0.3, 0.25, 0.3, 0.1, target.getBlockData());
                                world.spawnParticle(Particle.SWEEP_ATTACK, targetCenter.clone().add(0, 0.15, 0), 1, 0, 0, 0, 0);
                            }
                        } else {
                            // Attached stem fruit crops (MELON / PUMPKIN): harvest particles on fruit without breaking it
                            isHarvest = true;
                            if (entity instanceof CopperGolem cg) {
                                cg.setGolemState(CopperGolem.State.GETTING_ITEM);
                                if (cg.getEquipment() != null) {
                                    cg.getEquipment().setItemInMainHand(new ItemStack(golem.getCropType().getDropMaterial()));
                                }
                            }
                            world.playSound(targetCenter, Sound.BLOCK_CROP_BREAK, 0.45f, 1.1f);
                            world.spawnParticle(Particle.BLOCK, targetCenter, 12, 0.3, 0.25, 0.3, 0.1, visualBlock.getBlockData());
                            world.spawnParticle(Particle.SWEEP_ATTACK, targetCenter.clone().add(0, 0.15, 0), 1, 0, 0, 0, 0);
                        }

                        // 1 second later: deposit into chest ONLY on harvest AND when chest has room
                        final Entity capturedEntity = entity;
                        Bukkit.getScheduler().runTaskLater(plugin, () -> {
                            if (capturedEntity.isDead()) return;
                            Optional<Location> chestOpt = isHarvest ? chestManager.findFirstAvailableChestCenter(golem) : Optional.empty();
                            if (chestOpt.isPresent()) {
                                Location chestCenter = chestOpt.get();
                                faceTarget(capturedEntity, chestCenter, false);
                                Location chestTop = chestCenter.clone().add(0.0, 0.45, 0.0);
                                world.spawnParticle(Particle.WAX_ON, chestTop, 6, 0.25, 0.15, 0.25, 0.05);
                                world.playSound(chestTop, Sound.ENTITY_ITEM_PICKUP, 0.25f, 1.3f);
                                if (capturedEntity instanceof CopperGolem cg) {
                                    cg.setGolemState(CopperGolem.State.DROPPING_ITEM);
                                }
                                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                                    if (capturedEntity.isDead()) return;
                                    if (capturedEntity instanceof CopperGolem cg) {
                                        if (cg.getEquipment() != null) {
                                            cg.getEquipment().setItemInMainHand(null);
                                        }
                                        cg.setGolemState(CopperGolem.State.IDLE);
                                    }
                                }, 20L);
                            } else if (capturedEntity instanceof CopperGolem cg) {
                                if (cg.getEquipment() != null) {
                                    cg.getEquipment().setItemInMainHand(null);
                                }
                                cg.setGolemState(CopperGolem.State.IDLE);
                            }
                        }, 20L);
                        break;
                    }
                }
            }
        }, 80L, 80L);
    }

    private static void faceTarget(Entity entity, Location target, boolean includePitch) {
        Location origin = (entity instanceof LivingEntity living) ? living.getEyeLocation() : entity.getLocation();
        Vector dir = target.toVector().subtract(origin.toVector());
        if (dir.lengthSquared() > 0.0001) {
            Location calc = origin.clone().setDirection(dir);
            float yaw = calc.getYaw();
            float pitch = includePitch ? calc.getPitch() : 0f;
            entity.setRotation(yaw, pitch);
            if (entity instanceof LivingEntity living) {
                living.setBodyYaw(yaw);
            }
            if (entity instanceof Mob mob) {
                mob.lookAt(target, 360f, 180f);
            }
        }
    }

    public void stopVisualLoop() {
        if (ambientParticleTask != null) {
            ambientParticleTask.cancel();
            ambientParticleTask = null;
        }
        if (visualTask != null) {
            visualTask.cancel();
            visualTask = null;
        }
    }

    public void revalidateIfStale(GolemData golem) {
        if (!golem.isSupport()) {
            chestManager.flushToChest(golem, System.currentTimeMillis(), false);
        }
        plotScanner.scanNow(golem);
        persist(golem);
    }

    public Collection<GolemData> getAllGolems() {
        return Collections.unmodifiableCollection(golemsById.values());
    }

    private void ensureEntitySpawned(GolemData golem) {
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return;

        if (golem.getEntityUuid() != null) {
            Entity existing = Bukkit.getEntity(golem.getEntityUuid());
            if (existing != null && !existing.isDead()) {
                existing.setCustomNameVisible(false);
                entityToGolem.put(existing.getUniqueId(), golem.getId());
                ensureDisplaySpawned(golem);
                return;
            }
        }

        Location spawnLoc = new Location(world, golem.getX() + 0.5, golem.getY(), golem.getZ() + 0.5);
        for (Entity nearby : world.getNearbyEntities(spawnLoc, 1.5, 2.0, 1.5)) {
            if (nearby instanceof CopperGolem && !nearby.isDead()) {
                String tag = nearby.getPersistentDataContainer().get(keyEntityGolemId, PersistentDataType.STRING);
                if (golem.getId().toString().equals(tag)) {
                    nearby.setCustomNameVisible(false);
                    golem.setEntityUuid(nearby.getUniqueId());
                    entityToGolem.put(nearby.getUniqueId(), golem.getId());
                    ensureDisplaySpawned(golem);
                    return;
                }
            }
        }

        Entity spawned = world.spawnEntity(spawnLoc, EntityType.COPPER_GOLEM);
        if (spawned instanceof CopperGolem cg) {
            cg.setOxidizing(CopperGolem.Oxidizing.waxed());
            cg.setGolemState(CopperGolem.State.IDLE);
        }
        if (spawned instanceof LivingEntity living) {
            living.setAI(false);
            living.setCollidable(false);
            if (living.getEquipment() != null) {
                living.getEquipment().setItemInMainHandDropChance(0f);
            }
        }
        spawned.setGravity(false);
        spawned.setInvulnerable(true);
        spawned.setSilent(true);
        spawned.setPersistent(true);
        spawned.setCustomNameVisible(false);
        spawned.getPersistentDataContainer().set(keyEntityGolemId, PersistentDataType.STRING, golem.getId().toString());

        golem.setEntityUuid(spawned.getUniqueId());
        entityToGolem.put(spawned.getUniqueId(), golem.getId());
        ensureDisplaySpawned(golem);
    }

    private void ensureDisplaySpawned(GolemData golem) {
        World world = Bukkit.getWorld(golem.getWorldName());
        if (world == null) return;

        Location displayLoc = new Location(world, golem.getX() + 0.5, golem.getY() + 1.35, golem.getZ() + 0.5);
        UUID existingId = golemToDisplay.get(golem.getId());
        if (existingId != null) {
            Entity existing = Bukkit.getEntity(existingId);
            if (existing instanceof TextDisplay td && !td.isDead()) {
                td.text(TextUtil.buildGolemHologram(messages, golem, chestManager.isStorageFull(golem)));
                return;
            }
        }

        for (Entity nearby : world.getNearbyEntities(displayLoc, 1.5, 2.0, 1.5)) {
            if (nearby instanceof TextDisplay td) {
                String tag = td.getPersistentDataContainer().get(keyDisplayGolemId, PersistentDataType.STRING);
                if (golem.getId().toString().equals(tag)) {
                    golemToDisplay.put(golem.getId(), td.getUniqueId());
                    td.text(TextUtil.buildGolemHologram(messages, golem, chestManager.isStorageFull(golem)));
                    return;
                }
            }
        }

        TextDisplay display = (TextDisplay) world.spawnEntity(displayLoc, EntityType.TEXT_DISPLAY);
        display.setBillboard(Display.Billboard.CENTER);
        display.setShadowed(true);
        display.setSeeThrough(false);
        display.setBackgroundColor(Color.fromARGB(130, 18, 20, 24));
        display.setAlignment(TextDisplay.TextAlignment.CENTER);
        display.setPersistent(true);
        display.text(TextUtil.buildGolemHologram(messages, golem, chestManager.isStorageFull(golem)));
        display.getPersistentDataContainer().set(keyDisplayGolemId, PersistentDataType.STRING, golem.getId().toString());
        golemToDisplay.put(golem.getId(), display.getUniqueId());
    }

    public void updateDisplay(GolemData golem) {
        updateDisplay(golem, !golem.isSupport() && chestManager.isStorageFull(golem));
    }

    public void updateDisplay(GolemData golem, boolean storageFull) {
        UUID displayId = golemToDisplay.get(golem.getId());
        if (displayId == null) return;
        Entity ent = Bukkit.getEntity(displayId);
        if (ent instanceof TextDisplay td && !td.isDead()) {
            td.text(TextUtil.buildGolemHologram(messages, golem, storageFull));
        }
    }

    public void refreshAllDisplays() {
        for (GolemData g : golemsById.values()) {
            updateDisplay(g);
        }
    }

    private void removeDisplay(UUID golemId) {
        UUID displayId = golemToDisplay.remove(golemId);
        if (displayId != null) {
            Entity ent = Bukkit.getEntity(displayId);
            if (ent != null) {
                ent.remove();
            }
        }
    }
}
