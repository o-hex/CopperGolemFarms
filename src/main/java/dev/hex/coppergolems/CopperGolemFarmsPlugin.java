package dev.hex.coppergolems;

import dev.hex.coppergolems.command.GolemCommand;
import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.gui.GolemGui;
import dev.hex.coppergolems.gui.GuiConfig;
import dev.hex.coppergolems.item.CustomSeedManager;
import dev.hex.coppergolems.item.ItemTemplateManager;
import dev.hex.coppergolems.listener.GolemListener;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.placeholder.GolemPlaceholderExpansion;
import dev.hex.coppergolems.spatial.PlotScanner;
import dev.hex.coppergolems.spatial.SpatialIndex;
import dev.hex.coppergolems.storage.ChestManager;
import dev.hex.coppergolems.storage.GolemRepository;
import dev.hex.coppergolems.util.MessageManager;
import dev.hex.coppergolems.util.SchedulerCompat;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class CopperGolemFarmsPlugin extends JavaPlugin {
    private GolemRepository repository;
    private PlotScanner plotScanner;
    private ChestManager chestManager;
    private GolemManager golemManager;
    private GolemGui golemGui;
    private CustomSeedManager seedManager;
    private ItemTemplateManager itemTemplates;
    private MessageManager messages;
    private GuiConfig guiConfig;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        int defaultRadius = getConfig().getInt("default-radius", 2);
        int verticalRadius = getConfig().getInt("vertical-radius", 1);
        long debounceMs = getConfig().getLong("rescan-debounce-ms", 1000L);
        long trickleTicks = getConfig().getLong("active-chest-trickle-ticks", 20L);
        int internalBufferSlots = getConfig().getInt("internal-buffer-slots", 9);
        double primeSeedDropChance = getConfig().getDouble("prime-seed-drop-chance", 0.005);

        Map<CropType, Double> cropBaseRates = readCropBaseRates();

        repository = new GolemRepository(new File(getDataFolder(), "golems.db"));
        try {
            repository.init();
        } catch (SQLException e) {
            getLogger().severe("Failed to initialize SQLite database: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        itemTemplates = new ItemTemplateManager(this);
        itemTemplates.load();
        messages = new MessageManager(this);
        messages.load();
        guiConfig = new GuiConfig(this);
        guiConfig.load();

        ShardManager shardManager = new ShardManager(repository);
        GlobalBoostManager globalBoostManager = new GlobalBoostManager();
        Map<UUID, GolemData> golemsById = new ConcurrentHashMap<>();
        SpatialIndex spatialIndex = new SpatialIndex();
        plotScanner = new PlotScanner(
                this,
                verticalRadius,
                debounceMs,
                cropBaseRates,
                spatialIndex,
                golemsById,
                g -> {
                    if (chestManager != null) {
                        chestManager.flushToChest(g, System.currentTimeMillis(), false);
                    }
                }
        );
        chestManager = new ChestManager(this, golemsById, internalBufferSlots, trickleTicks, shardManager, globalBoostManager, g -> {
            if (golemManager != null) {
                golemManager.persist(g);
            }
        });
        golemManager = new GolemManager(
                this, repository, spatialIndex, plotScanner, chestManager, itemTemplates, messages, golemsById, defaultRadius, verticalRadius
        );

        seedManager = new CustomSeedManager(this, itemTemplates, primeSeedDropChance);
        golemGui = new GolemGui(this, golemManager, chestManager, shardManager, seedManager, messages, guiConfig);
        golemManager.setOnPickupCleanup(golemGui::forceClose);

        golemManager.loadAll();
        for (Player p : getServer().getOnlinePlayers()) {
            if (SchedulerCompat.isOwnedByCurrentRegion(p)) {
                golemManager.updatePlayerPosition(p);
            } else {
                SchedulerCompat.runAtEntity(this, p, () -> golemManager.updatePlayerPosition(p), null);
            }
        }
        golemManager.startVisualLoop();
        chestManager.start();
        golemGui.startLiveRefresh();

        getServer().getPluginManager().registerEvents(new GolemListener(golemManager, chestManager, seedManager, golemGui, messages), this);

        GolemCommand cmd = new GolemCommand(this, golemManager, seedManager, shardManager, itemTemplates, messages, guiConfig, globalBoostManager);
        var pluginCmd = getCommand("golem");
        if (pluginCmd != null) {
            pluginCmd.setExecutor(cmd);
            pluginCmd.setTabCompleter(cmd);
        }

        if (getServer().getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new GolemPlaceholderExpansion(this, golemManager, shardManager, globalBoostManager).register();
            getLogger().info("Registered PlaceholderAPI expansion (%golem_*%).");
        }

        getLogger().info("CopperGolemFarms enabled!");
    }

    public void reloadSettings() {
        reloadConfig();
        int defaultRadius = getConfig().getInt("default-radius", 2);
        int verticalRadius = getConfig().getInt("vertical-radius", 1);
        long debounceMs = getConfig().getLong("rescan-debounce-ms", 1000L);
        long trickleTicks = getConfig().getLong("active-chest-trickle-ticks", 20L);
        int internalBufferSlots = getConfig().getInt("internal-buffer-slots", 9);
        double primeSeedDropChance = getConfig().getDouble("prime-seed-drop-chance", 0.005);

        itemTemplates.reload();
        messages.reload();
        guiConfig.reload();
        seedManager.setDropChance(primeSeedDropChance);
        chestManager.updateSettings(internalBufferSlots, trickleTicks);
        plotScanner.updateSettings(verticalRadius, debounceMs, readCropBaseRates());
        golemManager.updateSettings(defaultRadius, verticalRadius);
        golemManager.refreshAllDisplays();
    }

    private Map<CropType, Double> readCropBaseRates() {
        Map<CropType, Double> cropBaseRates = new EnumMap<>(CropType.class);
        for (CropType crop : CropType.values()) {
            double rate = getConfig().getDouble("crops." + crop.name() + ".base-rate-per-tile", crop.getDefaultBaseRatePerTile());
            cropBaseRates.put(crop, rate);
        }
        return cropBaseRates;
    }

    @Override
    public void onDisable() {
        if (plotScanner != null) plotScanner.cancelAll();
        if (chestManager != null) chestManager.stop();
        if (golemGui != null) golemGui.stopLiveRefresh();
        if (golemManager != null) {
            golemManager.stopVisualLoop();
            for (GolemData g : golemManager.getAllGolems()) {
                golemManager.persist(g);
            }
        }
        if (repository != null) repository.close();
    }
}
