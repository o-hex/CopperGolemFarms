package dev.hex.coppergolems.util;

import dev.hex.coppergolems.model.CropType;
import dev.hex.coppergolems.model.GolemData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.format.TextDecoration;

import java.util.Locale;

public final class TextUtil {
    private static final TextColor COPPER = TextColor.fromHexString("#E08E45");
    private static final TextColor AMBER = TextColor.fromHexString("#F6C177");
    private static final TextColor MUTED = TextColor.fromHexString("#8E9297");
    private static final TextColor MINT = TextColor.fromHexString("#7BD389");
    private static final TextColor CORAL = TextColor.fromHexString("#E06C75");
    private static final TextColor SKY = TextColor.fromHexString("#7CC6FE");

    private static final String SMALL_CAPS = "ᴀʙᴄᴅᴇꜰɢʜɪᴊᴋʟᴍɴᴏᴘǫʀꜱᴛᴜᴠᴡxʏᴢ";

    private TextUtil() {}

    public static String toSmallCaps(String input) {
        StringBuilder sb = new StringBuilder(input.length());
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            if (c >= 'a' && c <= 'z') {
                sb.append(SMALL_CAPS.charAt(c - 'a'));
            } else if (c >= 'A' && c <= 'Z') {
                sb.append(SMALL_CAPS.charAt(c - 'A'));
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    public static String formatCropName(CropType crop) {
        return crop.getDisplayName();
    }

    public static TextColor cropColor(CropType crop) {
        return switch (crop) {
            case WHEAT -> TextColor.fromHexString("#F2D06B");
            case CARROT -> TextColor.fromHexString("#F28C38");
            case POTATO -> TextColor.fromHexString("#D4A373");
            case BEETROOT -> TextColor.fromHexString("#D95D67");
            case NETHER_WART -> TextColor.fromHexString("#C84B5B");
            case BAMBOO -> TextColor.fromHexString("#7BC950");
            case SUGAR_CANE -> TextColor.fromHexString("#8ED973");
            case CACTUS -> TextColor.fromHexString("#4F9D69");
            case MELON -> TextColor.fromHexString("#E05A5A");
            case PUMPKIN -> TextColor.fromHexString("#E88A38");
        };
    }

    public static Component buildGolemHologram(MessageManager messages, GolemData g, boolean storageFull) {
        String ocTag = g.getTotalOverclocks() > 0 ? " <#F6C177>+" + g.getTotalOverclocks() + " OC" : "";

        if (g.isSupport()) {
            int pct = (int) Math.round((g.getSupportMultiplier() - 1.0) * 100.0);
            int side = g.getRadius() * 2 + 1;
            var vars = java.util.Map.of(
                    "paths", g.getPathLabel(),
                    "oc_tag", ocTag,
                    "aura_pct", String.valueOf(pct),
                    "range", side + "x" + side,
                    "boosted", String.valueOf(g.getValidTiles())
            );
            return messages.get("hologram.support.line1", vars)
                    .append(Component.newline())
                    .append(messages.get("hologram.support.line2", vars))
                    .append(Component.newline())
                    .append(messages.get("hologram.support.line3", vars));
        }

        String cropLabel = formatCropName(g.getCropType());
        String overlapTag = g.getOverlapEfficiency() < 0.995
                ? " <#A89F96>· <#E06C75>" + String.format(Locale.ROOT, "%.0f%%", g.getOverlapEfficiency() * 100.0)
                : "";
        String boostTag = g.getSupportMultiplier() > 1.005
                ? " <#A89F96>· <#7CC6FE>+" + String.format(Locale.ROOT, "%.0f%%", (g.getSupportMultiplier() - 1.0) * 100.0)
                : "";
        int chestCount = g.getLinkedChests().size();
        String chestCountTag = chestCount > 1 ? " (" + chestCount + ")" : "";
        String chestStatusRaw = g.hasLinkedChest()
                ? messages.getRaw("hologram.harvester.chest-linked", "<#E08E45>ʟɪɴᴋᴇᴅ{chest_count_tag}")
                    .replace("{chest_count_tag}", chestCountTag)
                : messages.getRaw("hologram.harvester.chest-none", "<#E06C75>ɴᴏ ᴄʜᴇꜱᴛ");
        String bufTag = g.getInternalBufferCount() > 0
                ? " <#A89F96>· <#F3D5B5>ʙᴜꜰ " + g.getInternalBufferCount()
                : "";

        var vars = java.util.Map.of(
                "paths", g.getPathLabel(),
                "oc_tag", ocTag,
                "crop", cropLabel,
                "tiles", String.valueOf(g.getValidTiles()),
                "overlap_tag", overlapTag,
                "boost_tag", boostTag,
                "rate", String.format(Locale.ROOT, "%.2f", g.getCachedRatePerSec()),
                "chest_status", chestStatusRaw,
                "buf_tag", bufTag
        );

        Component line1 = messages.get("hologram.harvester.line1", vars);
        Component line2 = messages.get("hologram.harvester.line2", vars);
        Component line3;
        if (g.getEssenceCount() <= 0) {
            line3 = messages.get("hologram.harvester.line3-no-essence", vars);
        } else if (storageFull) {
            line3 = messages.get("hologram.harvester.line3-full", vars);
        } else {
            line3 = messages.get("hologram.harvester.line3-normal", vars);
        }

        return line1
                .append(Component.newline())
                .append(line2)
                .append(Component.newline())
                .append(line3);
    }
}
