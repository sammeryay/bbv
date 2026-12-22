package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.scheduler.BukkitTask;

import java.util.UUID;

/** Giving and removing vows, the cooldowns, and the action bar. */
public final class VowManager {

    private static final TextColor READY = TextColor.color(0x55FF55);
    private static final TextColor ACTIVE = TextColor.color(0xFF5555);
    private static final TextColor COOLDOWN = TextColor.color(0x9FEFFF);

    private final BbvPlugin plugin;
    private final VowState state = new VowState();
    private final MiniMessage mm = MiniMessage.miniMessage();
    private BukkitTask hudTask;

    private KirbyManager kirby;
    private IviManager ivi;

    public VowManager(BbvPlugin plugin) {
        this.plugin = plugin;
    }

    void attach(KirbyManager kirby, IviManager ivi) {
        this.kirby = kirby;
        this.ivi = ivi;
    }

    public VowState state() {
        return state;
    }

    public VowItems items() {
        return plugin.items();
    }

    // ------------------------------------------------------------------
    // Lifecycle
    // ------------------------------------------------------------------

    public void start() {
        stop();
        int ticks = Math.max(1, plugin.getConfig().getInt("hud.update-ticks", 4));
        hudTask = Bukkit.getScheduler().runTaskTimer(plugin, this::tickHud, 20L, ticks);
    }

    private void stop() {
        if (hudTask != null) {
            hudTask.cancel();
            hudTask = null;
        }
    }

    public void shutdown() {
        stop();
    }

    // ------------------------------------------------------------------
    // Who has what
    // ------------------------------------------------------------------

    /** The vow in the player's main hand, or null. */
    public VowType inMainHand(Player p) {
        return items().identify(p.getInventory().getItemInMainHand());
    }

    /** True if the player has this vow in the hotbar or offhand. */
    public boolean carries(Player p, VowType type) {
        PlayerInventory inv = p.getInventory();
        if (items().identify(inv.getItemInOffHand()) == type) {
            return true;
        }
        for (int i = 0; i < 9; i++) {
            if (items().identify(inv.getItem(i)) == type) {
                return true;
            }
        }
        return false;
    }

    /** True if the player has this vow anywhere in the inventory. */
    public boolean has(Player p, VowType type) {
        for (ItemStack item : p.getInventory().getContents()) {
            if (items().identify(item) == type) {
                return true;
            }
        }
        return false;
    }

    // ------------------------------------------------------------------
    // /bbv vow <kirby|ivi> set <player>   and   /bbv vow remove <player>
    // ------------------------------------------------------------------

    /** @return false if the player already has that vow. */
    public boolean give(Player p, VowType type) {
        if (has(p, type)) {
            return false;
        }
        for (ItemStack leftover : p.getInventory().addItem(items().create(type)).values()) {
            p.getWorld().dropItemNaturally(p.getLocation(), leftover);
        }
        return true;
    }

    /** Takes every vow from the player and ends anything those vows had going. @return how many were removed. */
    public int removeAll(Player p) {
        // Stop what is running first, so a swapped body is given back before the vow disappears.
        kirby.cancelFor(p);
        ivi.cancelFor(p);

        int removed = 0;
        ItemStack[] contents = p.getInventory().getContents();
        for (int i = 0; i < contents.length; i++) {
            if (items().isVow(contents[i])) {
                p.getInventory().setItem(i, null);
                removed++;
            }
        }
        if (items().isVow(p.getItemOnCursor())) {
            p.setItemOnCursor(null);
            removed++;
        }
        state.resetAll(p.getUniqueId());
        return removed;
    }

    // ------------------------------------------------------------------
    // Action bar: <icon> Ready! / Active / time left
    // ------------------------------------------------------------------

    private void tickHud() {
        if (!plugin.getConfig().getBoolean("hud.enabled", true)) {
            return;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isDead()) {
                continue;
            }
            Component line = hudLine(p);
            if (line != null) {
                p.sendActionBar(line);
            }
        }
    }

    private Component hudLine(Player p) {
        FileConfiguration c = plugin.getConfig();
        UUID id = p.getUniqueId();
        TextComponent.Builder b = Component.text();
        boolean any = false;
        for (VowType t : VowType.values()) {
            if (!carries(p, t)) {
                continue;
            }
            if (any) {
                b.append(Component.text("   "));
            }
            any = true;
            String icon = c.getString("icons." + t.id, "");
            if (icon != null && !icon.isEmpty()) {
                b.append(mm.deserialize(icon));
                b.append(Component.text(" "));
            }
            VowState.Status st = state.status(id, t);
            switch (st.phase()) {
                case READY -> b.append(Component.text("Ready!", READY));
                case ACTIVE -> b.append(Component.text("Active", ACTIVE));
                case COOLDOWN -> b.append(Component.text(VowState.formatTime(st.remainingMs()), COOLDOWN));
            }
        }
        return any ? b.build() : null;
    }
}
