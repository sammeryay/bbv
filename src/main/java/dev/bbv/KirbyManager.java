package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.Vector;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The Kirby Vow: hit a player and they are thrown out of their body.
 * <ul>
 *   <li>The victim becomes a spectator "soul" and is flung away from their body.</li>
 *   <li>The Kirby player takes over the body: the victim's items, health, effects and place are moved onto them.</li>
 *   <li>The soul gets its body back after 15 seconds, when it flies back into the body, or when the Kirby
 *       player double shifts. Then everybody is put back the way they were.</li>
 * </ul>
 * Both original states are also written to plugins/BucketsBindingVows/sessions.yml while a swap is going, so a crash
 * or a disconnect can never lose anybody's items.
 */
public final class KirbyManager {

    private enum Reason { TIME, TOUCH, RELEASED, QUIT, SHUTDOWN, SEPARATED, CANCELLED }

    private static final int FLING_TICKS = 10;
    private static final String K = "kirby.";

    private static final class Session {
        final UUID kirby;
        final UUID victim;
        final PlayerSnapshot kirbyOriginal;
        final PlayerSnapshot victimOriginal;
        final Location origin;       // where the Kirby player's own body was left
        final Location bodyStart;    // where the victim's body was when it was taken
        final Vector flingDir;
        final long endAt;
        final long graceUntil;
        BukkitTask task;
        int ticks;
        boolean ended;

        Session(UUID kirby, UUID victim, PlayerSnapshot kirbyOriginal, PlayerSnapshot victimOriginal,
                Location origin, Location bodyStart, Vector flingDir, long endAt, long graceUntil) {
            this.kirby = kirby;
            this.victim = victim;
            this.kirbyOriginal = kirbyOriginal;
            this.victimOriginal = victimOriginal;
            this.origin = origin;
            this.bodyStart = bodyStart;
            this.flingDir = flingDir;
            this.endAt = endAt;
            this.graceUntil = graceUntil;
        }
    }

    private final BbvPlugin plugin;
    private final VowManager vows;
    private final File file;
    private final YamlConfiguration data;

    private final Map<UUID, Session> byKirby = new HashMap<>();
    private final Map<UUID, Session> byVictim = new HashMap<>();
    /** Kirby players whose borrowed body died: they get themselves back when they respawn. */
    private final Map<UUID, Session> awaitingRespawn = new HashMap<>();
    private final Map<UUID, Long> lastSneak = new HashMap<>();

    public KirbyManager(BbvPlugin plugin, VowManager vows) {
        this.plugin = plugin;
        this.vows = vows;
        plugin.getDataFolder().mkdirs();
        this.file = new File(plugin.getDataFolder(), "sessions.yml");
        this.data = YamlConfiguration.loadConfiguration(file);
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    private long cooldownMs() {
        return (long) (Math.max(0.0, cfg().getDouble(K + "cooldown-seconds", 45.0)) * 1000);
    }

    /** True if this player is a soul that has left its body. */
    public boolean isGhost(UUID id) {
        return byVictim.containsKey(id);
    }

    /** True if this player is in the middle of a swap, on either side. */
    public boolean isInvolved(UUID id) {
        return byKirby.containsKey(id) || byVictim.containsKey(id);
    }

    // ==================================================================
    // Starting a swap
    // ==================================================================

    /** Whether a swap between these two could start right now. */
    public boolean canStart(Player kirby, Player victim) {
        UUID kid = kirby.getUniqueId();
        UUID vid = victim.getUniqueId();
        if (kid.equals(vid) || isInvolved(kid) || isInvolved(vid) || awaitingRespawn.containsKey(kid)
                || awaitingRespawn.containsKey(vid)) {
            return false;
        }
        if (vows.state().status(kid, VowType.KIRBY).phase() != VowState.Phase.READY) {
            return false;
        }
        GameMode vm = victim.getGameMode();
        return (vm == GameMode.SURVIVAL || vm == GameMode.ADVENTURE) && kirby.getGameMode() != GameMode.SPECTATOR
                && !victim.isDead() && !kirby.isDead() && kirby.getWorld().equals(victim.getWorld());
    }

    /** @return true if the swap started. */
    public boolean tryStart(Player kirby, Player victim) {
        if (!canStart(kirby, victim)) {
            return false;
        }
        UUID kid = kirby.getUniqueId();
        UUID vid = victim.getUniqueId();

        FileConfiguration c = cfg();
        PlayerSnapshot kirbyBody = PlayerSnapshot.capture(kirby);
        PlayerSnapshot victimBody = PlayerSnapshot.capture(victim);
        Location origin = kirby.getLocation().clone();
        Location bodyStart = victim.getLocation().clone();

        Vector dir = bodyStart.toVector().subtract(origin.toVector());
        dir.setY(0);
        if (dir.lengthSquared() < 1.0E-4) {
            dir = kirby.getLocation().getDirection();
            dir.setY(0);
        }
        if (dir.lengthSquared() < 1.0E-4) {
            dir = new Vector(0, 0, 1);
        }
        dir.normalize();

        long now = System.currentTimeMillis();
        long endAt = now + (long) (Math.max(1.0, c.getDouble(K + "duration-seconds", 15.0)) * 1000);
        long grace = now + (long) (Math.max(0.0, c.getDouble(K + "reentry-grace-seconds", 3.0)) * 1000);
        final Session s = new Session(kid, vid, kirbyBody, victimBody, origin, bodyStart, dir, endAt, grace);
        persist(s);

        byKirby.put(kid, s);
        byVictim.put(vid, s);
        vows.state().begin(kid, VowType.KIRBY);

        // 1) The body goes to the Kirby player: the victim's items, health and effects, in the victim's place.
        victimBody.apply(kirby);
        kirby.teleport(bodyStart);
        kirby.setVelocity(new Vector(0, 0, 0));

        // 2) The victim is left as a soul with nothing on them.
        PlayerSnapshot.empty(victim);
        victim.setGameMode(GameMode.SPECTATOR);
        victim.teleport(bodyStart);

        World w = bodyStart.getWorld();
        if (w != null) {
            w.playSound(bodyStart, Sound.ENTITY_ILLUSIONER_MIRROR_MOVE, SoundCategory.PLAYERS, 1.5f, 1.0f);
            w.playSound(bodyStart, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 1.0f, 0.6f);
            if (c.getBoolean(K + "particles", true)) {
                burst(bodyStart.clone().add(0, 1, 0));
            }
        }
        victim.sendMessage(Component.text("You were thrown out of your body by " + kirby.getName()
                + "! Fly back into it, or wait.", NamedTextColor.LIGHT_PURPLE));
        kirby.sendMessage(Component.text("You took over " + victim.getName() + "'s body. Double shift to give it back.",
                NamedTextColor.LIGHT_PURPLE));

        s.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tick(s), 1L, 1L);
        return true;
    }

    // ==================================================================
    // While it lasts
    // ==================================================================

    private void tick(Session s) {
        if (s.ended) {
            return;
        }
        Player k = Bukkit.getPlayer(s.kirby);
        Player v = Bukkit.getPlayer(s.victim);
        if (k == null || v == null || !k.isOnline() || !v.isOnline()) {
            end(s, Reason.QUIT);
            return;
        }
        if (k.isDead()) {
            return; // the death handler takes it from here
        }
        if (!k.getWorld().equals(v.getWorld())) {
            end(s, Reason.SEPARATED);
            return;
        }
        s.ticks++;
        FileConfiguration c = cfg();

        // A soul can't hop to somebody else's view (that would put it right on the body).
        if (v.getSpectatorTarget() != null) {
            v.setSpectatorTarget(null);
        }

        // The throw: the soul is carried away from the body over a few ticks.
        if (s.ticks <= FLING_TICKS) {
            double progress = (double) s.ticks / FLING_TICKS;
            double dist = Math.max(0.0, c.getDouble(K + "fling-distance", 14.0));
            double up = Math.max(0.0, c.getDouble(K + "fling-up", 5.0));
            Location target = s.bodyStart.clone().add(s.flingDir.clone().multiply(dist * progress))
                    .add(0, up * progress, 0);
            target.setYaw(v.getLocation().getYaw());
            target.setPitch(v.getLocation().getPitch());
            v.teleport(target);
        }

        long now = System.currentTimeMillis();
        if (now >= s.endAt) {
            end(s, Reason.TIME);
            return;
        }

        if (s.ticks % 5 == 0) {
            long left = Math.max(0, (s.endAt - now + 999) / 1000);
            v.sendActionBar(Component.text("Fly back into your body!  " + left + "s", NamedTextColor.LIGHT_PURPLE));
            if (c.getBoolean(K + "particles", true)) {
                beacon(k.getLocation());
            }
        }

        // The soul is back in its body when it gets close enough (but not right after the throw).
        if (now >= s.graceUntil) {
            double radius = Math.max(0.3, c.getDouble(K + "reentry-radius", 1.6));
            BoundingBox reach = k.getBoundingBox().clone().expand(radius);
            Location soul = v.getLocation();
            if (reach.contains(soul.getX(), soul.getY(), soul.getZ())) {
                end(s, Reason.TOUCH);
            }
        }
    }

    /** The Kirby player double shifted: the body is given back. */
    public void onSneak(PlayerToggleSneakEvent e) {
        if (!e.isSneaking()) {
            return;
        }
        Player p = e.getPlayer();
        Session s = byKirby.get(p.getUniqueId());
        if (s == null) {
            return;
        }
        long now = System.currentTimeMillis();
        long window = cfg().getLong(K + "double-sneak-ms", 400);
        Long last = lastSneak.put(p.getUniqueId(), now);
        if (last != null && now - last <= window) {
            lastSneak.remove(p.getUniqueId());
            end(s, Reason.RELEASED);
        }
    }

    // ==================================================================
    // Ending a swap: everybody gets back what is theirs
    // ==================================================================

    private void end(Session s, Reason reason) {
        if (s.ended) {
            return;
        }
        s.ended = true;
        if (s.task != null) {
            s.task.cancel();
        }
        byKirby.remove(s.kirby);
        byVictim.remove(s.victim);
        lastSneak.remove(s.kirby);

        Player k = Bukkit.getPlayer(s.kirby);
        Player v = Bukkit.getPlayer(s.victim);

        // What the body looks like now (the Kirby player may have used it: items spent, health lost, moved...)
        PlayerSnapshot body = k != null ? PlayerSnapshot.capture(k) : s.victimOriginal;
        Location bodyLoc = k != null ? k.getLocation().clone() : s.victimOriginal.location;

        if (v != null) {
            body.apply(v);
            if (bodyLoc != null) {
                v.teleport(bodyLoc);
            }
            v.setVelocity(new Vector(0, 0, 0));
            v.sendMessage(Component.text(switch (reason) {
                case TOUCH -> "You are back in your body.";
                case RELEASED -> "Your body was given back to you.";
                case TIME -> "Your soul returned to your body.";
                default -> "You are back in your body.";
            }, NamedTextColor.LIGHT_PURPLE));
        }
        if (k != null) {
            s.kirbyOriginal.apply(k);
            if (s.origin != null) {
                k.teleport(s.origin);
            }
            k.setVelocity(new Vector(0, 0, 0));
            k.sendMessage(Component.text("You are back in your own body.", NamedTextColor.LIGHT_PURPLE));
        }

        World w = bodyLoc != null ? bodyLoc.getWorld() : null;
        if (w != null) {
            w.playSound(bodyLoc, Sound.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 1.0f, 1.4f);
            if (cfg().getBoolean(K + "particles", true)) {
                burst(bodyLoc.clone().add(0, 1, 0));
            }
        }
        vows.state().finish(s.kirby, VowType.KIRBY, cooldownMs());
        data.set("sessions." + s.kirby, null);
        save();
    }

    /** /bbv vow remove: anything this player is part of is ended (and their cooldown cleared by the caller). */
    public void cancelFor(Player p) {
        Session s = byKirby.get(p.getUniqueId());
        if (s == null) {
            s = byVictim.get(p.getUniqueId());
        }
        if (s != null) {
            end(s, Reason.CANCELLED);
        }
    }

    /** A player left the server: everybody is given their body back before the game saves them. */
    public void onQuit(Player p) {
        Session s = byKirby.get(p.getUniqueId());
        if (s == null) {
            s = byVictim.get(p.getUniqueId());
        }
        if (s != null) {
            end(s, Reason.QUIT);
        }
        lastSneak.remove(p.getUniqueId());
    }

    public void shutdown() {
        for (Session s : new ArrayList<>(byKirby.values())) {
            end(s, Reason.SHUTDOWN);
        }
    }

    // ==================================================================
    // The borrowed body dies
    // ==================================================================

    /**
     * Called for every death. If the dead player was a Kirby player wearing somebody else's body, the swap is over:
     * the items that drop are the victim's, the victim's soul dies with the body, and the Kirby player gets
     * themselves back when they respawn.
     *
     * @return the player the dropped items really belong to, or null if this was a normal death.
     */
    public UUID onBodyDeath(PlayerDeathEvent e) {
        Player dead = e.getEntity();
        Session s = byKirby.get(dead.getUniqueId());
        if (s == null) {
            return null;
        }
        s.ended = true;
        if (s.task != null) {
            s.task.cancel();
        }
        byKirby.remove(s.kirby);
        byVictim.remove(s.victim);
        lastSneak.remove(s.kirby);
        awaitingRespawn.put(s.kirby, s);
        vows.state().finish(s.kirby, VowType.KIRBY, cooldownMs());

        Player v = Bukkit.getPlayer(s.victim);
        String victimName = v != null ? v.getName() : Bukkit.getOfflinePlayer(s.victim).getName();
        e.deathMessage(Component.text((victimName != null ? victimName : "A player") + " was killed while "
                + dead.getName() + " was in their body"));

        final Location deathLoc = dead.getLocation().clone();
        final boolean keepInventory = e.getKeepInventory();
        if (keepInventory && v != null) {
            // The items stay on the body, so they go to the soul, who is about to die with the keepInventory rule too.
            v.getInventory().setContents(dead.getInventory().getContents());
            dead.getInventory().clear();
        }
        if (v != null && v.isOnline()) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                v.setGameMode(s.victimOriginal.mode);
                if (!keepInventory) {
                    v.getInventory().clear();
                }
                v.teleport(deathLoc);
                v.setHealth(0.0); // the soul dies with its body
                markDone(s.kirby, false);
            });
        }
        return s.victim;
    }

    /** The Kirby player who died as somebody else's body comes back as themselves. */
    public void onRespawn(PlayerRespawnEvent e) {
        Player p = e.getPlayer();
        Session s = awaitingRespawn.remove(p.getUniqueId());
        if (s == null) {
            return;
        }
        if (s.origin != null) {
            e.setRespawnLocation(s.origin);
        }
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && !isKirbyDone(s.kirby)) {
                s.kirbyOriginal.apply(p);
                if (s.origin != null) {
                    p.teleport(s.origin);
                }
                markDone(s.kirby, true);
            }
        });
    }

    // ==================================================================
    // The file: a safety net for crashes and for players who are away
    // ==================================================================

    private void persist(Session s) {
        String path = "sessions." + s.kirby;
        data.set(path + ".victim", s.victim.toString());
        data.set(path + ".kirby-done", false);
        data.set(path + ".victim-done", false);
        s.kirbyOriginal.save(data.createSection(path + ".kirby-body"));
        s.victimOriginal.save(data.createSection(path + ".victim-body"));
        save();
    }

    private boolean isKirbyDone(UUID kirby) {
        return !data.contains("sessions." + kirby) || data.getBoolean("sessions." + kirby + ".kirby-done");
    }

    /** One side of a leftover session has been put right. When both have, the entry is deleted. */
    private void markDone(UUID kirby, boolean kirbySide) {
        String path = "sessions." + kirby;
        if (!data.contains(path)) {
            return;
        }
        data.set(path + (kirbySide ? ".kirby-done" : ".victim-done"), true);
        if (data.getBoolean(path + ".kirby-done") && data.getBoolean(path + ".victim-done")) {
            data.set(path, null);
        }
        save();
    }

    /** A player joined: if a crash left them without their body or their items, they get them back now. */
    public void recoverOnJoin(Player p) {
        ConfigurationSection root = data.getConfigurationSection("sessions");
        if (root == null) {
            return;
        }
        UUID me = p.getUniqueId();
        for (String key : new ArrayList<>(root.getKeys(false))) {
            UUID kirbyId;
            UUID victimId;
            try {
                kirbyId = UUID.fromString(key);
                victimId = UUID.fromString(root.getString(key + ".victim", ""));
            } catch (IllegalArgumentException ex) {
                continue;
            }
            if (byKirby.containsKey(kirbyId) || awaitingRespawn.containsKey(kirbyId)) {
                continue; // still going on, or about to be put right at respawn
            }
            if (me.equals(kirbyId) && !root.getBoolean(key + ".kirby-done")) {
                PlayerSnapshot snap = PlayerSnapshot.load(root.getConfigurationSection(key + ".kirby-body"));
                snap.apply(p);
                if (snap.location != null) {
                    p.teleport(snap.location);
                }
                markDone(kirbyId, true);
            } else if (me.equals(victimId) && !root.getBoolean(key + ".victim-done")) {
                PlayerSnapshot snap = PlayerSnapshot.load(root.getConfigurationSection(key + ".victim-body"));
                snap.apply(p);
                if (snap.location != null) {
                    p.teleport(snap.location);
                }
                markDone(kirbyId, false);
            }
        }
    }

    private void save() {
        try {
            data.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save sessions.yml: " + e.getMessage());
        }
    }

    // ==================================================================
    // Particles
    // ==================================================================

    private void burst(Location at) {
        World w = at.getWorld();
        if (w == null) {
            return;
        }
        w.spawnParticle(Particle.END_ROD, at, 24, 0.4, 0.7, 0.4, 0.1);
        w.spawnParticle(Particle.HEART, at.clone().add(0, 0.5, 0), 6, 0.4, 0.4, 0.4, 0);
        Particle.DustOptions pink = new Particle.DustOptions(Color.fromRGB(0xFF8FD8), 1.6f);
        for (int i = 0; i < 30; i++) {
            double a = Math.random() * Math.PI * 2;
            double r = 0.3 + Math.random() * 0.9;
            w.spawnParticle(Particle.DUST, at.getX() + Math.cos(a) * r, at.getY() + (Math.random() - 0.5) * 1.4,
                    at.getZ() + Math.sin(a) * r, 1, 0, 0, 0, 0, pink);
        }
    }

    /** A pink column of light over the body so the soul can find it. */
    private void beacon(Location body) {
        World w = body.getWorld();
        if (w == null) {
            return;
        }
        Particle.DustOptions pink = new Particle.DustOptions(Color.fromRGB(0xFF8FD8), 1.5f);
        for (double y = 0.5; y <= 9.0; y += 0.75) {
            w.spawnParticle(Particle.DUST, body.getX(), body.getY() + y, body.getZ(), 1, 0.12, 0, 0.12, 0, pink);
        }
        w.spawnParticle(Particle.END_ROD, body.getX(), body.getY() + 2.2, body.getZ(), 2, 0.2, 0.3, 0.2, 0.01);
    }
}
