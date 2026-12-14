package dev.hex.coppergolems.placeholder;

import dev.hex.coppergolems.CopperGolemFarmsPlugin;
import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.text.NumberFormat;
import java.util.Collection;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

/**
 * PlaceholderAPI expansion providing %golem_<placeholder>% placeholders.
 */
public final class GolemPlaceholderExpansion extends PlaceholderExpansion {
    private final CopperGolemFarmsPlugin plugin;
    private final GolemManager golemManager;
    private final ShardManager shardManager;
    private final GlobalBoostManager globalBoostManager;

    public GolemPlaceholderExpansion(
            CopperGolemFarmsPlugin plugin,
            GolemManager golemManager,
            ShardManager shardManager,
            GlobalBoostManager globalBoostManager
    ) {
        this.plugin = plugin;
        this.golemManager = golemManager;
        this.shardManager = shardManager;
        this.globalBoostManager = globalBoostManager;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "golem";
    }

    @Override
    public @NotNull String getAuthor() {
        return String.join(", ", plugin.getPluginMeta().getAuthors());
    }

    @Override
    public @NotNull String getVersion() {
        return plugin.getPluginMeta().getVersion();
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        return resolve(
                player != null ? player.getUniqueId() : null,
                params,
                golemManager.getAllGolems(),
                shardManager,
                globalBoostManager
        );
    }

    public static @Nullable String resolve(
            @Nullable UUID playerId,
            @NotNull String params,
            @NotNull Collection<GolemData> allGolems,
            @NotNull ShardManager shardManager,
            @NotNull GlobalBoostManager globalBoostManager
    ) {
        String key = params.toLowerCase(Locale.ROOT);

        // Server-wide placeholders (do not require a player)
        switch (key) {
            case "boost" -> {
                return String.format(Locale.ROOT, "%.2fx", globalBoostManager.getCurrentMultiplier());
            }
            case "boost_active" -> {
                return Boolean.toString(globalBoostManager.getCurrentMultiplier() > 1.0 && globalBoostManager.getRemainingMillis() > 0L);
            }
            case "boost_remaining" -> {
                return String.valueOf(globalBoostManager.getRemainingMillis() / 1000L);
            }
            case "server_count" -> {
                return String.valueOf(allGolems.size());
            }
            case "server_rate" -> {
                double rate = 0.0;
                for (GolemData g : allGolems) {
                    if (!g.isSupport()) {
                        rate += g.getCachedRatePerSec();
                    }
                }
                return String.format(Locale.ROOT, "%.2f", rate);
            }
        }

        if (playerId == null) {
            return "";
        }

        switch (key) {
            case "shards" -> {
                return String.valueOf(shardManager.getShards(playerId));
            }
            case "shards_formatted" -> {
                return NumberFormat.getIntegerInstance(Locale.US).format(shardManager.getShards(playerId));
            }
        }

        // Per-crop placeholders: %golem_crop_<crop>_count% and %golem_crop_<crop>_rate%
        if (key.startsWith("crop_")) {
            if (key.endsWith("_count")) {
                String rawCrop = key.substring("crop_".length(), key.length() - "_count".length());
                Optional<CropType> crop = CropType.fromString(rawCrop);
                if (crop.isEmpty()) return null;
                int count = 0;
                for (GolemData g : allGolems) {
                    if (!g.isSupport() && g.getOwnerUuid().equals(playerId) && g.getCropType() == crop.get()) {
                        count++;
                    }
                }
                return String.valueOf(count);
            }
            if (key.endsWith("_rate")) {
                String rawCrop = key.substring("crop_".length(), key.length() - "_rate".length());
                Optional<CropType> crop = CropType.fromString(rawCrop);
                if (crop.isEmpty()) return null;
                double rate = 0.0;
                for (GolemData g : allGolems) {
                    if (!g.isSupport() && g.getOwnerUuid().equals(playerId) && g.getCropType() == crop.get()) {
                        rate += g.getCachedRatePerSec();
                    }
                }
                return String.format(Locale.ROOT, "%.2f", rate);
            }
            return null;
        }

        // Player aggregate placeholders
        int totalCount = 0;
        int harvesters = 0;
        int support = 0;
        int totalTiles = 0;
        int totalBuffer = 0;
        int totalOc = 0;
        double totalRate = 0.0;

        for (GolemData g : allGolems) {
            if (!g.getOwnerUuid().equals(playerId)) continue;
            totalCount++;
            totalOc += g.getTotalOverclocks();
            if (g.isSupport()) {
                support++;
            } else {
                harvesters++;
                totalTiles += g.getValidTiles();
                totalBuffer += g.getInternalBufferCount();
                totalRate += g.getCachedRatePerSec();
            }
        }

        return switch (key) {
            case "count" -> String.valueOf(totalCount);
            case "harvesters" -> String.valueOf(harvesters);
            case "support" -> String.valueOf(support);
            case "total_rate" -> String.format(Locale.ROOT, "%.2f", totalRate);
            case "total_rate_hr" -> String.format(Locale.ROOT, "%.0f", totalRate * 3600.0);
            case "total_tiles" -> String.valueOf(totalTiles);
            case "total_buffer" -> String.valueOf(totalBuffer);
            case "total_overclocks" -> String.valueOf(totalOc);
            default -> null;
        };
    }
}
