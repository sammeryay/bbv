package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.ArrayList;
import java.util.List;

/** Builds and recognizes the vow gems. */
public final class VowItems {

    private final BbvPlugin plugin;
    private final NamespacedKey typeKey;
    private final MiniMessage mm = MiniMessage.miniMessage();

    public VowItems(BbvPlugin plugin) {
        this.plugin = plugin;
        this.typeKey = new NamespacedKey(plugin, "vow_type");
    }

    public ItemStack create(VowType type) {
        FileConfiguration c = plugin.getConfig();
        String base = "items." + type.id + ".";

        Material material = Material.ECHO_SHARD;
        Material m = Material.matchMaterial(c.getString(base + "material", "ECHO_SHARD"));
        if (m != null && m.isItem()) {
            material = m;
        }

        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        meta.displayName(mm.deserialize(c.getString(base + "name", type.displayName)));
        meta.lore(lore(type));
        meta.setMaxStackSize(1);

        NamespacedKey model = NamespacedKey.fromString(c.getString(base + "item-model", "bbv:" + type.id + "_vow"));
        if (model != null) {
            meta.setItemModel(model);
        }
        meta.getPersistentDataContainer().set(typeKey, PersistentDataType.STRING, type.id);
        stack.setItemMeta(meta);
        return stack;
    }

    /** Which vow this stack is, or null if it isn't one. */
    public VowType identify(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) {
            return null;
        }
        String id = item.getItemMeta().getPersistentDataContainer().get(typeKey, PersistentDataType.STRING);
        return VowType.fromId(id);
    }

    public boolean isVow(ItemStack item) {
        return identify(item) != null;
    }

    // ------------------------------------------------------------------
    // Tooltip: (Binding Vow), Ability, and for the IVI vow its Curses
    // ------------------------------------------------------------------

    private List<Component> lore(VowType type) {
        FileConfiguration c = plugin.getConfig();
        List<Component> lore = new ArrayList<>();

        String tagHex = c.getString("items.tagline-color", "#9E6DD7");
        lore.add(mm.deserialize("<!italic><" + tagHex + ">(" + escape(c.getString("items.tagline", "Binding Vow"))
                + ")</" + tagHex + ">"));
        int pad = Math.max(0, c.getInt("items.tooltip-padding-spaces", 34));
        lore.add(pad > 0 ? Component.text(" ".repeat(pad)) : Component.empty());

        String hex = c.getString(type.base() + "color", "#FFFFFF");
        String icon = c.getString("icons." + type.id, "");
        String iconPart = (icon == null || icon.isEmpty()) ? "" : "<white>" + icon + "</white> ";

        lore.add(mm.deserialize("<!italic><#F3D9FF><bold>Ability</bold></#F3D9FF>"));
        String abilityName = escape(c.getString(type.base() + "ability-name", type.displayName));
        String hint = type == VowType.KIRBY ? "Hit a player" : "Hit the air, again to throw";
        lore.add(mm.deserialize("<!italic><gray>- </gray>" + iconPart + "<" + hex + ">" + abilityName + "</" + hex + ">"
                + " <dark_gray>(" + hint + ")</dark_gray>"));

        if (type == VowType.IVI) {
            lore.add(Component.empty());
            lore.add(mm.deserialize("<!italic><#FF9A9A><bold>Curses</bold></#FF9A9A>"));
            String hearts = trim(c.getDouble("ivi.curse-hearts", 2));
            String secs = trim(c.getDouble("ivi.curse-seconds", 20));
            lore.add(mm.deserialize("<!italic><gray>- <#FF6B6B>" + escape(c.getString("ivi.curse-name", "Blood Price"))
                    + "</#FF6B6B> <dark_gray>(-" + hearts + " hearts for " + secs + "s per fireball)</dark_gray>"));
            lore.add(mm.deserialize("<!italic><gray>- <#FF6B6B>" + escape(c.getString("ivi.burn-name", "Overcharge"))
                    + "</#FF6B6B> <dark_gray>(burns you at full charge until you throw)</dark_gray>"));
        }
        return lore;
    }

    private static String escape(String s) {
        return s.replace("<", "\\<");
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
