package dev.hex.coppergolems.command;

import dev.hex.coppergolems.CopperGolemFarmsPlugin;
import dev.hex.coppergolems.economy.GlobalBoostManager;
import dev.hex.coppergolems.economy.ShardManager;
import dev.hex.coppergolems.entity.GolemManager;
import dev.hex.coppergolems.gui.GuiConfig;
import dev.hex.coppergolems.item.CustomSeedManager;
import dev.hex.coppergolems.item.ItemTemplateManager;
import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import dev.hex.coppergolems.util.MessageManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

public final class GolemCommand implements CommandExecutor, TabCompleter {
    private static final Pattern VALID_ITEM_ID = Pattern.compile("[a-zA-Z0-9_-]+");

    private final CopperGolemFarmsPlugin plugin;
    private final GolemManager golemManager;
    private final CustomSeedManager seedManager;
    private final ShardManager shardManager;
    private final ItemTemplateManager itemTemplates;
    private final MessageManager messages;
    private final GuiConfig guiConfig;
    private final GlobalBoostManager globalBoostManager;

    public GolemCommand(
            CopperGolemFarmsPlugin plugin,
            GolemManager golemManager,
            CustomSeedManager seedManager,
            ShardManager shardManager,
            ItemTemplateManager itemTemplates,
            MessageManager messages,
            GuiConfig guiConfig,
            GlobalBoostManager globalBoostManager
    ) {
        this.plugin = plugin;
        this.golemManager = golemManager;
        this.seedManager = seedManager;
        this.shardManager = shardManager;
        this.itemTemplates = itemTemplates;
        this.messages = messages;
        this.guiConfig = guiConfig;
        this.globalBoostManager = globalBoostManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            sender.sendMessage(Component.text("Usage: /golem give <crop|support> | /golem essence <crop> [amt] | /golem shards <give|get> <player> [amt] | /golem boost <mult|status> [min] | /golem item <save|reload|list> | /golem reload | /golem list", NamedTextColor.YELLOW));
            return true;
        }

        if (args[0].equalsIgnoreCase("reload")) {
            plugin.reloadSettings();
            messages.send(sender, "commands.reloaded");
            return true;
        }

        if (args[0].equalsIgnoreCase("list")) {
            var all = golemManager.getAllGolems();
            sender.sendMessage(Component.text("Active Copper Golems: " + all.size(), NamedTextColor.GOLD));
            for (GolemData g : all) {
                sender.sendMessage(Component.text(
                        String.format(Locale.ROOT, " - %s %s at (%d,%d,%d) | tiles=%d | rate=%.2f/s",
                                g.getCropType().name(), g.getPathLabel(), g.getX(), g.getY(), g.getZ(),
                                g.getValidTiles(), g.getCachedRatePerSec()),
                        NamedTextColor.GRAY
                ));
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("give")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Component.text("Only players can use /golem give.", NamedTextColor.RED));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /golem give <wheat|carrot|potato|beetroot|nether_wart|bamboo|sugar_cane|cactus|melon|pumpkin|support>", NamedTextColor.YELLOW));
                return true;
            }
            if (args[1].equalsIgnoreCase("support")) {
                giveOrDrop(player, golemManager.createSupportGolemItem());
                player.sendMessage(Component.text("Given Support Copper Golem.", NamedTextColor.AQUA));
                return true;
            }
            Optional<CropType> crop = CropType.fromString(args[1]);
            if (crop.isEmpty()) {
                sender.sendMessage(Component.text("Unknown crop: " + args[1], NamedTextColor.RED));
                return true;
            }
            giveOrDrop(player, golemManager.createGolemItem(crop.get()));
            player.sendMessage(Component.text("Given Copper Golem (" + crop.get().name() + " 0-0-0).", NamedTextColor.GREEN));
            return true;
        }

        if (args[0].equalsIgnoreCase("essence") || args[0].equalsIgnoreCase("seed")) {
            if (!(sender instanceof Player player)) {
                sender.sendMessage(Component.text("Only players can use /golem essence.", NamedTextColor.RED));
                return true;
            }
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /golem seed <crop> [amount]", NamedTextColor.YELLOW));
                return true;
            }
            Optional<CropType> crop = CropType.fromString(args[1]);
            if (crop.isEmpty()) {
                sender.sendMessage(Component.text("Unknown crop: " + args[1], NamedTextColor.RED));
                return true;
            }
            int amt = 1;
            if (args.length >= 3) {
                try {
                    amt = Integer.parseInt(args[2]);
                } catch (NumberFormatException e) {
                    sender.sendMessage(Component.text("Invalid amount.", NamedTextColor.RED));
                    return true;
                }
                if (amt <= 0 || amt > 2304) {
                    sender.sendMessage(Component.text("Amount must be between 1 and 2304.", NamedTextColor.RED));
                    return true;
                }
            }
            ItemStack sample = seedManager.createSeed(crop.get(), 1);
            int maxStack = Math.max(1, sample.getMaxStackSize());
            int remaining = amt;
            while (remaining > 0) {
                int batch = Math.min(remaining, maxStack);
                giveOrDrop(player, seedManager.createSeed(crop.get(), batch));
                remaining -= batch;
            }
            player.sendMessage(Component.text("Given " + amt + " Prime " + crop.get().name() + " Seed(s).", NamedTextColor.GOLD));
            return true;
        }

        if (args[0].equalsIgnoreCase("shards")) {
            if (args.length < 3) {
                sender.sendMessage(Component.text("Usage: /golem shards <give|get> <player> [amount]", NamedTextColor.YELLOW));
                return true;
            }
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(Component.text("Player not online: " + args[2], NamedTextColor.RED));
                return true;
            }
            if (args[1].equalsIgnoreCase("get")) {
                sender.sendMessage(Component.text(target.getName() + " has " + shardManager.getShards(target.getUniqueId()) + " Shards.", NamedTextColor.LIGHT_PURPLE));
                return true;
            }
            if (args[1].equalsIgnoreCase("give") && args.length >= 4) {
                try {
                    long amt = Long.parseLong(args[3]);
                    if (amt <= 0) {
                        sender.sendMessage(Component.text("Amount must be > 0.", NamedTextColor.RED));
                        return true;
                    }
                    shardManager.addShards(target.getUniqueId(), amt);
                    sender.sendMessage(Component.text("Gave " + amt + " Shards to " + target.getName() + " (new balance: " + shardManager.getShards(target.getUniqueId()) + ").", NamedTextColor.LIGHT_PURPLE));
                } catch (NumberFormatException e) {
                    sender.sendMessage(Component.text("Invalid amount.", NamedTextColor.RED));
                }
                return true;
            }
            sender.sendMessage(Component.text("Usage: /golem shards <give|get> <player> [amount]", NamedTextColor.YELLOW));
            return true;
        }

        if (args[0].equalsIgnoreCase("boost")) {
            if (args.length == 1 || args[1].equalsIgnoreCase("status")) {
                double mult = globalBoostManager.getCurrentMultiplier();
                long remSec = globalBoostManager.getRemainingMillis() / 1000L;
                if (mult > 1.0 && remSec > 0) {
                    sender.sendMessage(Component.text(String.format(Locale.ROOT, "Active Server-Wide Boost: %.2fx (%ds remaining)", mult, remSec), NamedTextColor.GOLD));
                } else {
                    sender.sendMessage(Component.text("No active Server-Wide Boost (1.0x).", NamedTextColor.GRAY));
                }
                return true;
            }
            if (args.length < 3) {
                sender.sendMessage(Component.text("Usage: /golem boost <multiplier> <minutes> | /golem boost status", NamedTextColor.YELLOW));
                return true;
            }
            try {
                double mult = Double.parseDouble(args[1]);
                long minutes = Long.parseLong(args[2]);
                if (!Double.isFinite(mult) || mult <= 1.0 || minutes <= 0) {
                    sender.sendMessage(Component.text("Multiplier must be finite > 1.0 and minutes > 0.", NamedTextColor.RED));
                    return true;
                }
                globalBoostManager.activateBoost(mult, minutes * 60_000L);
                Bukkit.broadcast(Component.text(String.format(Locale.ROOT, "★ Server-Wide Copper Golem Boost: %.2fx output for %d minutes!", mult, minutes), NamedTextColor.GOLD));
            } catch (NumberFormatException e) {
                sender.sendMessage(Component.text("Usage: /golem boost <multiplier> <minutes>", NamedTextColor.RED));
            }
            return true;
        }

        if (args[0].equalsIgnoreCase("item")) {
            if (args.length < 2) {
                sender.sendMessage(Component.text("Usage: /golem item <save <id>|reload|list>", NamedTextColor.YELLOW));
                return true;
            }
            if (args[1].equalsIgnoreCase("reload")) {
                itemTemplates.reload();
                sender.sendMessage(Component.text("Reloaded items.yml templates (" + itemTemplates.getTemplateIds().size() + " templates).", NamedTextColor.GREEN));
                return true;
            }
            if (args[1].equalsIgnoreCase("list")) {
                sender.sendMessage(Component.text("Item templates in items.yml: " + String.join(", ", itemTemplates.getTemplateIds()), NamedTextColor.GOLD));
                return true;
            }
            if (args[1].equalsIgnoreCase("save")) {
                if (!(sender instanceof Player player)) {
                    sender.sendMessage(Component.text("Only players can save a held item.", NamedTextColor.RED));
                    return true;
                }
                if (args.length < 3) {
                    sender.sendMessage(Component.text("Usage: /golem item save <id> (e.g., golem_item, prime_seed, wrench)", NamedTextColor.YELLOW));
                    return true;
                }
                if (!VALID_ITEM_ID.matcher(args[2]).matches()) {
                    sender.sendMessage(Component.text("Invalid template ID. Use only letters, numbers, underscores, or hyphens.", NamedTextColor.RED));
                    return true;
                }
                ItemStack held = player.getInventory().getItemInMainHand();
                if (held.getType().isAir()) {
                    sender.sendMessage(Component.text("Hold the custom item you want to save in your main hand.", NamedTextColor.RED));
                    return true;
                }
                try {
                    itemTemplates.saveFromItem(args[2], held);
                    sender.sendMessage(Component.text("Saved held item NBT & display to items.yml under '" + args[2].toLowerCase(Locale.ROOT) + "'. Edit name/lore placeholders in items.yml and run /golem item reload.", NamedTextColor.GREEN));
                } catch (IOException e) {
                    sender.sendMessage(Component.text("Failed to save items.yml: " + e.getMessage(), NamedTextColor.RED));
                }
                return true;
            }
            sender.sendMessage(Component.text("Usage: /golem item <save <id>|reload|list>", NamedTextColor.YELLOW));
            return true;
        }

        sender.sendMessage(Component.text("Unknown subcommand. Use /golem give, seed, shards, boost, item, reload, or list.", NamedTextColor.RED));
        return true;
    }

    private static void giveOrDrop(Player player, ItemStack stack) {
        Map<Integer, ItemStack> leftover = player.getInventory().addItem(stack);
        for (ItemStack rem : leftover.values()) {
            player.getWorld().dropItemNaturally(player.getLocation(), rem);
        }
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return List.of("give", "essence", "shards", "boost", "item", "reload", "list");
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("give") || args[0].equalsIgnoreCase("essence") || args[0].equalsIgnoreCase("seed"))) {
            List<String> list = new ArrayList<>(Arrays.stream(CropType.values()).map(c -> c.name().toLowerCase(Locale.ROOT)).toList());
            if (args[0].equalsIgnoreCase("give")) {
                list.add("support");
            }
            return list;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("shards")) {
            return List.of("give", "get");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("shards")) {
            return Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("boost")) {
            return List.of("status", "2.0");
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("item")) {
            return List.of("save", "reload", "list");
        }
        if (args.length == 3 && args[0].equalsIgnoreCase("item") && args[1].equalsIgnoreCase("save")) {
            List<String> ids = new ArrayList<>(itemTemplates.getTemplateIds());
            if (!ids.contains(ItemTemplateManager.ID_GOLEM)) ids.add(ItemTemplateManager.ID_GOLEM);
            if (!ids.contains(ItemTemplateManager.ID_PRIME_SEED)) ids.add(ItemTemplateManager.ID_PRIME_SEED);
            if (!ids.contains(ItemTemplateManager.ID_WRENCH)) ids.add(ItemTemplateManager.ID_WRENCH);
            return ids;
        }
        return Collections.emptyList();
    }
}
