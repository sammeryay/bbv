package dev.bbv;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Everything that makes up a player's "body": inventory, health, hunger, experience, effects, game mode and place.
 * The Kirby Vow moves a body from one player to another with these, so a snapshot can also be written to a file
 * (to put things right after a crash).
 */
final class PlayerSnapshot {

    ItemStack[] contents = new ItemStack[0];
    int heldSlot;
    double health = 20.0;
    double absorption;
    int food = 20;
    float saturation;
    float exhaustion;
    int level;
    float exp;
    int fireTicks;
    int air = 300;
    float fallDistance;
    List<PotionEffect> effects = new ArrayList<>();
    GameMode mode = GameMode.SURVIVAL;
    Location location;

    static PlayerSnapshot capture(Player p) {
        PlayerSnapshot s = new PlayerSnapshot();
        s.contents = cloneAll(p.getInventory().getContents());
        s.heldSlot = p.getInventory().getHeldItemSlot();
        s.health = p.getHealth();
        s.absorption = p.getAbsorptionAmount();
        s.food = p.getFoodLevel();
        s.saturation = p.getSaturation();
        s.exhaustion = p.getExhaustion();
        s.level = p.getLevel();
        s.exp = p.getExp();
        s.fireTicks = p.getFireTicks();
        s.air = p.getRemainingAir();
        s.fallDistance = p.getFallDistance();
        s.effects = new ArrayList<>(p.getActivePotionEffects());
        s.mode = p.getGameMode();
        s.location = p.getLocation().clone();
        return s;
    }

    /** Puts this body onto the player (the place is not touched, teleport separately). */
    void apply(Player p) {
        p.getInventory().setContents(cloneAll(contents));
        p.getInventory().setHeldItemSlot(Math.max(0, Math.min(8, heldSlot)));

        for (PotionEffect active : new ArrayList<>(p.getActivePotionEffects())) {
            p.removePotionEffect(active.getType());
        }
        for (PotionEffect e : effects) {
            p.addPotionEffect(e);
        }

        AttributeInstance max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20.0 : max.getValue();
        p.setHealth(Math.max(0.5, Math.min(cap, health)));
        p.setAbsorptionAmount(Math.max(0.0, absorption));
        p.setFoodLevel(food);
        p.setSaturation(saturation);
        p.setExhaustion(exhaustion);
        p.setLevel(level);
        p.setExp(exp);
        p.setFireTicks(fireTicks);
        p.setRemainingAir(air);
        p.setFallDistance(fallDistance);
        p.setGameMode(mode);
    }

    /** An empty body: nothing in the pockets, no effects (used for the soul that has left its body). */
    static void empty(Player p) {
        p.getInventory().clear();
        for (PotionEffect active : new ArrayList<>(p.getActivePotionEffects())) {
            p.removePotionEffect(active.getType());
        }
        p.setFireTicks(0);
    }

    private static ItemStack[] cloneAll(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in.length];
        for (int i = 0; i < in.length; i++) {
            out[i] = in[i] == null ? null : in[i].clone();
        }
        return out;
    }

    // ------------------------------------------------------------------
    // File form
    // ------------------------------------------------------------------

    void save(ConfigurationSection s) {
        s.set("contents", Arrays.asList(contents));
        s.set("held-slot", heldSlot);
        s.set("health", health);
        s.set("absorption", absorption);
        s.set("food", food);
        s.set("saturation", (double) saturation);
        s.set("exhaustion", (double) exhaustion);
        s.set("level", level);
        s.set("exp", (double) exp);
        s.set("fire", fireTicks);
        s.set("air", air);
        s.set("effects", effects);
        s.set("mode", mode.name());
        s.set("location", location);
    }

    static PlayerSnapshot load(ConfigurationSection s) {
        PlayerSnapshot p = new PlayerSnapshot();
        List<?> raw = s.getList("contents");
        if (raw != null) {
            p.contents = new ItemStack[raw.size()];
            for (int i = 0; i < raw.size(); i++) {
                p.contents[i] = raw.get(i) instanceof ItemStack it ? it : null;
            }
        }
        p.heldSlot = s.getInt("held-slot");
        p.health = s.getDouble("health", 20.0);
        p.absorption = s.getDouble("absorption");
        p.food = s.getInt("food", 20);
        p.saturation = (float) s.getDouble("saturation");
        p.exhaustion = (float) s.getDouble("exhaustion");
        p.level = s.getInt("level");
        p.exp = (float) s.getDouble("exp");
        p.fireTicks = s.getInt("fire");
        p.air = s.getInt("air", 300);
        List<?> eff = s.getList("effects");
        if (eff != null) {
            for (Object o : eff) {
                if (o instanceof PotionEffect e) {
                    p.effects.add(e);
                }
            }
        }
        try {
            p.mode = GameMode.valueOf(s.getString("mode", "SURVIVAL"));
        } catch (IllegalArgumentException e) {
            p.mode = GameMode.SURVIVAL;
        }
        Object loc = s.get("location");
        if (loc instanceof Location l) {
            p.location = l;
        }
        return p;
    }
}
