package dev.bbv;

import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/** What the IVI Vow needs from the server's events: no fireball or curse is left behind. */
public final class IviListener implements Listener {

    private final IviManager ivi;

    public IviListener(IviManager ivi) {
        this.ivi = ivi;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        ivi.onQuit(e.getPlayer());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        ivi.onDeath(e.getEntity());
    }
}
