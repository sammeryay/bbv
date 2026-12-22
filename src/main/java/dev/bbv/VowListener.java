package dev.bbv;

import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * Using the vows (left click) and keeping them soulbound.
 * <ul>
 *   <li>Kirby Vow: hit a player with it in your main hand.</li>
 *   <li>IVI Vow: hit the air with it in your main hand (again to throw).</li>
 * </ul>
 */
public final class VowListener implements Listener {

    private final BbvPlugin plugin;
    private final VowManager vows;
    private final KirbyManager kirby;
    private final IviManager ivi;

    // Vows taken off a dying player, handed back when they respawn.
    private final File pendingFile;
    private final YamlConfiguration pending;

    public VowListener(BbvPlugin plugin, VowManager vows, KirbyManager kirby, IviManager ivi) {
        this.plugin = plugin;
        this.vows = vows;
        this.kirby = kirby;
        this.ivi = ivi;
        plugin.getDataFolder().mkdirs();
        this.pendingFile = new File(plugin.getDataFolder(), "soulbound-pending.yml");
        this.pending = YamlConfiguration.loadConfiguration(pendingFile);
    }

    private boolean soulbound() {
        return plugin.getConfig().getBoolean("soulbound", true);
    }

    private boolean isVow(ItemStack item) {
        return vows.items().isVow(item);
    }

    // ------------------------------------------------------------------
    // IVI Vow: hit the air
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onInteract(PlayerInteractEvent e) {
        if (e.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Action action = e.getAction();
        if (action != Action.LEFT_CLICK_AIR && action != Action.LEFT_CLICK_BLOCK) {
            return;
        }
        if (vows.items().identify(e.getItem()) == VowType.IVI) {
            // A swing at the air starts or throws; a swing at a block can only throw a fireball that is already up.
            ivi.onSwing(e.getPlayer(), action == Action.LEFT_CLICK_AIR);
        }
    }

    // ------------------------------------------------------------------
    // Kirby Vow: hit a player.   IVI Vow: hitting something also throws a fireball that is up.
    // ------------------------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent e) {
        if (ivi.isDealing() || e.getCause() != EntityDamageEvent.DamageCause.ENTITY_ATTACK
                || !(e.getDamager() instanceof Player attacker)) {
            return;
        }
        VowType held = vows.inMainHand(attacker);
        if (held == VowType.KIRBY && e.getEntity() instanceof Player victim) {
            if (kirby.canStart(attacker, victim)) {
                e.setCancelled(true); // the hit throws the soul out, it doesn't hurt
                Bukkit.getScheduler().runTask(plugin, () -> kirby.tryStart(attacker, victim));
            }
        } else if (held == VowType.IVI) {
            if (ivi.throwOnMelee(attacker)) {
                e.setCancelled(true);
            }
        }
    }

    // ------------------------------------------------------------------
    // Soulbound: can't be dropped, stored, or lost on death
    // ------------------------------------------------------------------

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (soulbound() && isVow(e.getItemDrop().getItemStack())) {
            e.setCancelled(true);
            e.getPlayer().sendMessage(plugin.msg("vow-soulbound"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (!soulbound() || !(e.getWhoClicked() instanceof Player p)) {
            return;
        }
        var top = e.getView().getTopInventory();
        int topSize = top.getSize();
        boolean clickedTop = e.getRawSlot() >= 0 && e.getRawSlot() < topSize;
        boolean block = false;

        if (clickedTop && isVow(e.getCursor())) {
            block = true;
        }
        if (e.isShiftClick() && !clickedTop && isVow(e.getCurrentItem()) && top.getType() != InventoryType.CRAFTING) {
            block = true;
        }
        if (e.getAction() == InventoryAction.HOTBAR_SWAP && clickedTop) {
            ItemStack swap = e.getClick() == ClickType.SWAP_OFFHAND
                    ? p.getInventory().getItemInOffHand()
                    : p.getInventory().getItem(e.getHotbarButton());
            if (isVow(swap)) {
                block = true;
            }
        }
        if (block) {
            e.setCancelled(true);
            p.sendMessage(plugin.msg("vow-soulbound"));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrag(InventoryDragEvent e) {
        if (!soulbound() || !isVow(e.getOldCursor())) {
            return;
        }
        int topSize = e.getView().getTopInventory().getSize();
        for (int slot : e.getRawSlots()) {
            if (slot < topSize) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onItemFrame(PlayerInteractEntityEvent e) {
        if (!soulbound() || !(e.getRightClicked() instanceof ItemFrame)) {
            return;
        }
        if (isVow(e.getPlayer().getInventory().getItem(e.getHand()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (soulbound() && isVow(e.getPlayerItem())) {
            e.setCancelled(true);
        }
    }

    /**
     * A vow never drops on death; it is kept and handed back on respawn. If the dead player was a Kirby player
     * wearing somebody else's body, the items (and the vows among them) belong to that somebody else.
     */
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDeath(PlayerDeathEvent e) {
        UUID owner = kirby.onBodyDeath(e);
        if (owner == null) {
            owner = e.getEntity().getUniqueId();
        }
        if (!soulbound()) {
            return;
        }
        List<ItemStack> kept = new ArrayList<>();
        Iterator<ItemStack> it = e.getDrops().iterator();
        while (it.hasNext()) {
            ItemStack drop = it.next();
            if (isVow(drop)) {
                kept.add(drop);
                it.remove();
            }
        }
        if (!kept.isEmpty()) {
            pending.set("pending." + owner, kept);
            savePending();
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> returnVows(p));
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && !p.isDead()) {
                returnVows(p);
            }
        });
    }

    private void returnVows(Player p) {
        String path = "pending." + p.getUniqueId();
        if (!pending.contains(path)) {
            return;
        }
        List<?> raw = pending.getList(path);
        pending.set(path, null);
        savePending();
        if (raw == null) {
            return;
        }
        for (Object o : raw) {
            if (o instanceof ItemStack item) {
                for (ItemStack leftover : p.getInventory().addItem(item).values()) {
                    p.getWorld().dropItemNaturally(p.getLocation(), leftover);
                }
            }
        }
    }

    private void savePending() {
        try {
            pending.save(pendingFile);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not save soulbound-pending.yml: " + ex.getMessage());
        }
    }
}
