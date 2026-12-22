package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

/** Bucket's Binding Vows: gems that give a power and take a price. */
public final class BbvPlugin extends JavaPlugin {

    private final MiniMessage mm = MiniMessage.miniMessage();
    private VowItems items;
    private VowManager vows;
    private KirbyManager kirby;
    private IviManager ivi;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        this.items = new VowItems(this);
        this.vows = new VowManager(this);
        this.kirby = new KirbyManager(this, vows);
        this.ivi = new IviManager(this, vows);
        vows.attach(kirby, ivi);

        getServer().getPluginManager().registerEvents(new VowListener(this, vows, kirby, ivi), this);
        getServer().getPluginManager().registerEvents(new KirbyListener(this, kirby), this);
        getServer().getPluginManager().registerEvents(new IviListener(ivi), this);

        BbvCommand command = new BbvCommand(this);
        PluginCommand pc = getCommand("bbv");
        if (pc != null) {
            pc.setExecutor(command);
            pc.setTabCompleter(command);
        }

        Bukkit.getScheduler().runTask(this, () -> vows.start());
    }

    @Override
    public void onDisable() {
        // Give everybody their body back before the server saves the players.
        if (kirby != null) {
            kirby.shutdown();
        }
        if (ivi != null) {
            ivi.shutdown();
        }
        if (vows != null) {
            vows.shutdown();
        }
    }

    public void reload() {
        reloadConfig();
        vows.start();
    }

    public VowItems items() {
        return items;
    }

    public VowManager vows() {
        return vows;
    }

    /** Reads messages.<key> from config.yml and parses it as MiniMessage. */
    public Component msg(String key) {
        String raw = getConfig().getString("messages." + key, "<red>Missing message: " + key);
        return mm.deserialize(raw);
    }
}
