package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.FluidCollisionMode;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.BoundingBox;
import org.bukkit.util.RayTraceResult;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/**
 * The IVI Vow: hit the air to conjure a fireball above your head, hit the air again to throw it.
 * <ul>
 *   <li>While it is above your head a "Fireball" boss bar (only you see it) fills up. The fuller it is, the bigger
 *       the fireball and the harder it hits (up to 8 hearts).</li>
 *   <li>Curse 1: every fireball takes 2 hearts of max health away for 20 seconds, then gives them back.</li>
 *   <li>Curse 2: once the bar is full you burn until you throw the fireball (or die).</li>
 * </ul>
 */
public final class IviManager {

    private static final String I = "ivi.";

    private static final class Charge {
        final UUID holder;
        int ticks;
        boolean maxed;
        BossBar bar;
        BukkitTask task;

        Charge(UUID holder) {
            this.holder = holder;
        }
    }

    private final BbvPlugin plugin;
    private final VowManager vows;
    private final NamespacedKey curseKey;

    private final Map<UUID, Charge> charging = new HashMap<>();
    private final Map<UUID, AttributeModifier> curses = new HashMap<>();
    private final Map<UUID, BukkitTask> curseTasks = new HashMap<>();
    private final Set<BukkitTask> flying = new HashSet<>();

    /** True while the fireball itself is dealing damage, so the listeners ignore it. */
    private boolean dealing;

    public IviManager(BbvPlugin plugin, VowManager vows) {
        this.plugin = plugin;
        this.vows = vows;
        this.curseKey = new NamespacedKey(plugin, "ivi_hearts_curse");
    }

    private FileConfiguration cfg() {
        return plugin.getConfig();
    }

    public boolean isDealing() {
        return dealing;
    }

    public boolean isCharging(Player p) {
        return charging.containsKey(p.getUniqueId());
    }

    private long cooldownMs() {
        return (long) (Math.max(0.0, cfg().getDouble(I + "cooldown-seconds", 60.0)) * 1000);
    }

    private int minHoldTicks() {
        return Math.max(0, cfg().getInt(I + "min-hold-ticks", 4));
    }

    // ==================================================================
    // Hitting the air: the first time conjures the fireball, the next time throws it
    // ==================================================================

    /** The holder swung with the IVI Vow in their main hand. {@code allowStart} is false for swings at blocks. */
    public void onSwing(Player p, boolean allowStart) {
        if (p.isDead()) {
            return;
        }
        UUID id = p.getUniqueId();
        Charge c = charging.get(id);
        if (c != null) {
            if (c.ticks >= minHoldTicks()) {
                throwFireball(p, c);
            }
            return;
        }
        if (!allowStart || p.getGameMode() == GameMode.SPECTATOR) {
            return;
        }
        if (vows.state().status(id, VowType.IVI).phase() != VowState.Phase.READY) {
            return;
        }
        startCharge(p);
    }

    /** A melee hit with the vow while a fireball is up counts as the throw. @return true if it threw. */
    public boolean throwOnMelee(Player p) {
        Charge c = charging.get(p.getUniqueId());
        if (c == null || c.ticks < minHoldTicks()) {
            return false;
        }
        throwFireball(p, c);
        return true;
    }

    // ==================================================================
    // Charging
    // ==================================================================

    private void startCharge(Player p) {
        UUID id = p.getUniqueId();
        vows.state().begin(id, VowType.IVI);
        applyHeartsCurse(p);

        final Charge c = new Charge(id);
        c.bar = Bukkit.createBossBar("Fireball", BarColor.RED, BarStyle.SOLID);
        c.bar.setProgress(0.03); // starts low
        c.bar.addPlayer(p);  // only the holder sees it
        charging.put(id, c);

        p.getWorld().playSound(p.getLocation(), Sound.ITEM_FIRECHARGE_USE, SoundCategory.PLAYERS, 1.2f, 0.8f);
        c.task = Bukkit.getScheduler().runTaskTimer(plugin, () -> tickCharge(c), 1L, 1L);
    }

    private double chargeFraction(Charge c) {
        double needed = Math.max(1.0, cfg().getDouble(I + "charge-seconds", 8.0) * 20.0);
        return Math.min(1.0, c.ticks / needed);
    }

    private void tickCharge(Charge c) {
        Player p = Bukkit.getPlayer(c.holder);
        if (p == null || !p.isOnline() || p.isDead()) {
            abort(c.holder, true);
            return;
        }
        c.ticks++;
        double f = chargeFraction(c);
        c.bar.setProgress(Math.max(0.03, f));

        Location pos = fireballPos(p, f);
        World w = p.getWorld();
        if (cfg().getBoolean(I + "particles", true)) {
            drawFireball(w, pos, f, 1.0);
        }
        if (c.ticks % 10 == 0) {
            w.playSound(pos, Sound.BLOCK_FIRE_AMBIENT, SoundCategory.PLAYERS, 0.7f, (float) (0.7 + f * 0.8));
        }

        // Curse 2: at a full bar you burn until you throw it.
        if (f >= 1.0) {
            if (!c.maxed) {
                c.maxed = true;
                w.playSound(p.getLocation(), Sound.ENTITY_BLAZE_AMBIENT, SoundCategory.PLAYERS, 1.2f, 0.6f);
                p.sendMessage(Component.text("The fireball is at its limit and it is burning you! Throw it!",
                        NamedTextColor.RED));
            }
            if (c.ticks % 10 == 0) {
                burnSelf(p);
            }
        }
    }

    private void burnSelf(Player p) {
        double hearts = Math.max(0.0, cfg().getDouble(I + "burn-hearts-per-second", 1.0)) * 0.5; // every half second
        p.setFireTicks(40);
        if (hearts > 0) {
            p.setNoDamageTicks(0);
            // Magic damage so fire resistance and armor can't make the curse go away.
            p.damage(hearts * 2.0, DamageSource.builder(DamageType.MAGIC).build());
        }
    }

    /** Above the head, a bit higher the bigger the fireball is. */
    private Location fireballPos(Player p, double f) {
        return p.getLocation().add(0, p.getHeight() + 0.45 + radius(f), 0);
    }

    private double radius(double f) {
        return 0.2 + 0.7 * f;
    }

    /** The fireball is drawn with particles. {@code scale} lets the flying one be a little smaller. */
    private void drawFireball(World w, Location pos, double f, double scale) {
        ThreadLocalRandom rnd = ThreadLocalRandom.current();
        double r = radius(f) * scale;
        int n = (int) Math.max(8, 12 + 36 * f);
        Particle.DustOptions orange = new Particle.DustOptions(Color.fromRGB(0xFF5A1F), (float) (1.2 + 1.6 * f));
        for (int i = 0; i < n; i++) {
            Vector d = new Vector(rnd.nextGaussian(), rnd.nextGaussian(), rnd.nextGaussian());
            if (d.lengthSquared() < 1.0E-6) {
                continue;
            }
            d.normalize().multiply(r * Math.cbrt(rnd.nextDouble()));
            w.spawnParticle(Particle.FLAME, pos.getX() + d.getX(), pos.getY() + d.getY(), pos.getZ() + d.getZ(),
                    1, 0, 0, 0, 0);
            if (i % 3 == 0) {
                w.spawnParticle(Particle.DUST, pos.getX() + d.getX(), pos.getY() + d.getY(), pos.getZ() + d.getZ(),
                        1, 0, 0, 0, 0, orange);
            }
        }
        if (rnd.nextInt(5) == 0) {
            w.spawnParticle(Particle.LAVA, pos, 1);
        }
    }

    // ==================================================================
    // Curse 1: max hearts taken away for a while
    // ==================================================================

    private void applyHeartsCurse(Player p) {
        FileConfiguration c = cfg();
        double hearts = Math.max(0.0, c.getDouble(I + "curse-hearts", 2.0));
        long ticks = (long) (Math.max(1.0, c.getDouble(I + "curse-seconds", 20.0)) * 20);
        UUID id = p.getUniqueId();
        removeCurse(id, false);
        if (hearts <= 0) {
            return;
        }
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max == null) {
            return;
        }
        AttributeModifier mod = new AttributeModifier(curseKey, -hearts * 2.0, AttributeModifier.Operation.ADD_NUMBER);
        max.addTransientModifier(mod);
        curses.put(id, mod);
        double cap = max.getValue();
        if (p.getHealth() > cap) {
            p.setHealth(Math.max(1.0, cap));
        }
        curseTasks.put(id, Bukkit.getScheduler().runTaskLater(plugin, () -> removeCurse(id, true), ticks));
        p.sendMessage(Component.text("The fireball costs you " + trim(hearts) + " hearts for "
                + trim(ticks / 20.0) + " seconds.", NamedTextColor.RED));
    }

    private void removeCurse(UUID id, boolean tell) {
        BukkitTask t = curseTasks.remove(id);
        if (t != null) {
            t.cancel();
        }
        AttributeModifier mod = curses.remove(id);
        if (mod == null) {
            return;
        }
        Player p = Bukkit.getPlayer(id);
        if (p == null) {
            return; // the modifier is not saved, so it is gone with the session
        }
        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        if (max != null) {
            max.removeModifier(mod);
        }
        if (tell) {
            p.sendMessage(Component.text("Your hearts are back.", NamedTextColor.GREEN));
        }
    }

    // ==================================================================
    // Throwing
    // ==================================================================

    private void throwFireball(Player p, Charge c) {
        FileConfiguration cf = cfg();
        double f = chargeFraction(c);
        double min = Math.max(0.0, cf.getDouble(I + "min-damage-hearts", 1.0));
        double max = Math.max(min, cf.getDouble(I + "max-damage-hearts", 8.0));
        double hearts = min + (max - min) * f;

        Location start = fireballPos(p, f);
        Location eye = p.getEyeLocation();
        // Fly from the fireball to the spot the player is looking at.
        Vector aim = eye.toVector().add(eye.getDirection().normalize().multiply(40.0));
        Vector dir = aim.subtract(start.toVector());
        if (dir.lengthSquared() < 1.0E-6) {
            dir = eye.getDirection();
        }
        dir.normalize();

        boolean wasBurning = c.maxed;
        endCharge(c);
        vows.state().finish(c.holder, VowType.IVI, cooldownMs());
        if (wasBurning) {
            p.setFireTicks(0); // the throw puts the fire out
        }
        p.getWorld().playSound(start, Sound.ENTITY_GHAST_SHOOT, SoundCategory.PLAYERS, 1.4f, (float) (1.3 - 0.5 * f));
        launch(p.getUniqueId(), start, dir, f, hearts);
    }

    private void endCharge(Charge c) {
        charging.remove(c.holder);
        if (c.task != null) {
            c.task.cancel();
        }
        if (c.bar != null) {
            c.bar.removeAll();
        }
    }

    private void launch(UUID holder, Location start, Vector dir, double f, double hearts) {
        final World w = start.getWorld();
        if (w == null) {
            return;
        }
        FileConfiguration cf = cfg();
        final double speed = Math.max(0.2, cf.getDouble(I + "speed", 1.1));
        final double range = Math.max(5.0, cf.getDouble(I + "range", 80.0));
        final double rayRadius = 0.35 + 0.65 * f;
        final boolean particles = cf.getBoolean(I + "particles", true);
        final Location pos = start.clone();
        final Vector direction = dir.clone().normalize();
        final Vector velocity = direction.clone().multiply(speed);

        BukkitRunnable runnable = new BukkitRunnable() {
            double travelled = 0;

            @Override
            public void run() {
                RayTraceResult hit = w.rayTrace(pos, direction, speed, FluidCollisionMode.NEVER, true, rayRadius,
                        entity -> isTarget(holder, entity));
                if (hit != null && hit.getHitPosition() != null) {
                    Vector at = hit.getHitPosition();
                    impact(holder, w, new Location(w, at.getX(), at.getY(), at.getZ()), f, hearts);
                    cancel();
                    return;
                }
                pos.add(velocity);
                travelled += speed;
                if (particles) {
                    drawFireball(w, pos, f, 0.75);
                    w.spawnParticle(Particle.SMALL_FLAME, pos, 3, 0.1, 0.1, 0.1, 0.02);
                }
                if (travelled >= range) {
                    w.spawnParticle(Particle.LAVA, pos, 6, 0.3, 0.3, 0.3, 0);
                    cancel();
                }
            }
        };
        BukkitTask task = runnable.runTaskTimer(plugin, 0L, 1L);
        flying.removeIf(BukkitTask::isCancelled);
        flying.add(task);
    }

    /** Anything the fireball can hit: not the thrower, no spectators, no armor stands, mobs if allowed. */
    private boolean isTarget(UUID holder, Entity e) {
        if (!(e instanceof LivingEntity le) || le.getUniqueId().equals(holder) || le instanceof ArmorStand
                || le.isDead()) {
            return false;
        }
        if (le instanceof Player pl) {
            return pl.getGameMode() != GameMode.SPECTATOR;
        }
        return cfg().getBoolean(I + "affect-mobs", true);
    }

    private void impact(UUID holder, World w, Location at, double f, double hearts) {
        FileConfiguration cf = cfg();
        double rMin = Math.max(0.5, cf.getDouble(I + "splash-radius-min", 1.5));
        double rMax = Math.max(rMin, cf.getDouble(I + "splash-radius-max", 4.0));
        double radius = rMin + (rMax - rMin) * f;
        int igniteTicks = (int) (Math.max(0.0, cf.getDouble(I + "ignite-seconds", 4.0)) * 20);
        Player thrower = Bukkit.getPlayer(holder);

        w.playSound(at, Sound.ENTITY_GENERIC_EXPLODE, SoundCategory.PLAYERS, (float) (1.0 + f), (float) (1.3 - 0.4 * f));
        w.playSound(at, Sound.ITEM_FIRECHARGE_USE, SoundCategory.PLAYERS, 1.2f, 0.7f);
        if (cf.getBoolean(I + "particles", true)) {
            w.spawnParticle(Particle.EXPLOSION_EMITTER, at, 1);
            w.spawnParticle(Particle.FLAME, at, (int) (30 + 90 * f), radius / 2, radius / 3, radius / 2, 0.08);
            w.spawnParticle(Particle.LAVA, at, (int) (8 + 20 * f), radius / 2, radius / 3, radius / 2, 0);
        }

        for (Entity e : w.getNearbyEntities(at, radius, radius, radius)) {
            if (!isTarget(holder, e)) {
                continue;
            }
            LivingEntity le = (LivingEntity) e;
            double dist = Math.sqrt(distanceSq(at, le.getBoundingBox()));
            if (dist > radius) {
                continue;
            }
            double factor = 1.0 - 0.5 * (dist / radius); // full damage in the middle, half at the edge
            hurt(thrower, le, hearts * factor);
            if (igniteTicks > 0) {
                le.setFireTicks(Math.max(le.getFireTicks(), igniteTicks));
            }
            Vector push = le.getLocation().add(0, le.getHeight() / 2.0, 0).toVector().subtract(at.toVector());
            if (push.lengthSquared() > 1.0E-6) {
                push.normalize().multiply(0.3 + 0.7 * f);
                push.setY(push.getY() + 0.25 + 0.35 * f);
                le.setVelocity(le.getVelocity().add(push));
            }
        }
    }

    private void hurt(Player thrower, LivingEntity target, double hearts) {
        double damage = hearts * 2.0;
        if (damage <= 0) {
            return;
        }
        dealing = true;
        try {
            target.setNoDamageTicks(0);
            if (cfg().getBoolean(I + "ignore-armor", true)) {
                var builder = DamageSource.builder(DamageType.OUT_OF_WORLD);
                if (thrower != null) {
                    builder = builder.withCausingEntity(thrower).withDirectEntity(thrower);
                }
                target.damage(damage, builder.build());
            } else if (thrower != null) {
                target.damage(damage, thrower);
            } else {
                target.damage(damage);
            }
        } finally {
            dealing = false;
        }
    }

    private static double distanceSq(Location p, BoundingBox bb) {
        double dx = Math.max(Math.max(bb.getMinX() - p.getX(), 0), p.getX() - bb.getMaxX());
        double dy = Math.max(Math.max(bb.getMinY() - p.getY(), 0), p.getY() - bb.getMaxY());
        double dz = Math.max(Math.max(bb.getMinZ() - p.getZ(), 0), p.getZ() - bb.getMaxZ());
        return dx * dx + dy * dy + dz * dz;
    }

    // ==================================================================
    // Clean-up
    // ==================================================================

    /** Drops a fireball that is being charged. {@code cooldown} starts the cooldown, otherwise it is just ended. */
    private void abort(UUID id, boolean cooldown) {
        Charge c = charging.get(id);
        if (c != null) {
            endCharge(c);
            if (cooldown) {
                vows.state().finish(id, VowType.IVI, cooldownMs());
            }
        }
        removeCurse(id, false);
        Player p = Bukkit.getPlayer(id);
        if (p != null && c != null && c.maxed) {
            p.setFireTicks(0);
        }
    }

    /** /bbv vow remove: no fireball, no curse. */
    public void cancelFor(Player p) {
        abort(p.getUniqueId(), false);
    }

    public void onQuit(Player p) {
        abort(p.getUniqueId(), true);
    }

    public void onDeath(Player p) {
        abort(p.getUniqueId(), true);
    }

    public void shutdown() {
        for (UUID id : new ArrayList<>(charging.keySet())) {
            abort(id, false);
        }
        for (UUID id : new ArrayList<>(curses.keySet())) {
            removeCurse(id, false);
        }
        for (BukkitTask t : new ArrayList<>(flying)) {
            t.cancel();
        }
        flying.clear();
    }

    private static String trim(double v) {
        return v == Math.floor(v) ? String.valueOf((long) v) : String.valueOf(v);
    }
}
