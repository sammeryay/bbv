package dev.bbv;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;

/** What the Kirby Vow needs from the server's events. */
public final class KirbyListener implements Listener {

    private final BbvPlugin plugin;
    private final KirbyManager kirby;

    public KirbyListener(BbvPlugin plugin, KirbyManager kirby) {
        this.plugin = plugin;
        this.kirby = kirby;
    }

    /** Double shift: the Kirby player gives the body back. */
    @EventHandler
    public void onSneak(PlayerToggleSneakEvent e) {
        kirby.onSneak(e);
    }

    /** A soul can't use the spectator menu to jump straight to its body. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        if (e.getCause() == PlayerTeleportEvent.TeleportCause.SPECTATE && kirby.isGhost(e.getPlayer().getUniqueId())) {
            e.setCancelled(true);
        }
    }

    /** Runs first, so the bodies are back where they belong before the game saves the players. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        kirby.onQuit(e.getPlayer());
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) {
                kirby.recoverOnJoin(p);
            }
        });
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        kirby.onRespawn(e);
    }
}
