package dev.bbv;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;

/**
 * /bbv vow kirby set <username>   gives the Kirby Vow
 * /bbv vow ivi set <username>     gives the IVI Vow
 * /bbv vow remove <username>      removes all their vows
 * /bbv reload
 */
public final class BbvCommand implements CommandExecutor, TabCompleter {

    private final BbvPlugin plugin;

    public BbvCommand(BbvPlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!sender.hasPermission("bbv.admin")) {
            sender.sendMessage(plugin.msg("no-permission"));
            return true;
        }
        if (args.length == 0) {
            usage(sender);
            return true;
        }
        switch (args[0].toLowerCase()) {
            case "vow" -> vow(sender, args);
            case "reload" -> {
                plugin.reload();
                sender.sendMessage(Component.text("Bucket's Binding Vows reloaded.", NamedTextColor.GREEN));
            }
            default -> usage(sender);
        }
        return true;
    }

    private void vow(CommandSender sender, String[] args) {
        if (args.length < 3) {
            usage(sender);
            return;
        }
        String second = args[1].toLowerCase();

        // /bbv vow remove <username>
        if (second.equals("remove")) {
            Player target = Bukkit.getPlayerExact(args[2]);
            if (target == null) {
                sender.sendMessage(Component.text("Player not found (they have to be online).", NamedTextColor.RED));
                return;
            }
            int removed = plugin.vows().removeAll(target);
            sender.sendMessage(Component.text(removed == 0
                    ? target.getName() + " didn't have any vows."
                    : "Removed " + removed + " vow(s) from " + target.getName() + ".",
                    removed == 0 ? NamedTextColor.GRAY : NamedTextColor.GREEN));
            return;
        }

        // /bbv vow <kirby|ivi> set <username>
        VowType type = VowType.fromId(second);
        if (type == null || args.length < 4 || !args[2].equalsIgnoreCase("set")) {
            usage(sender);
            return;
        }
        Player target = Bukkit.getPlayerExact(args[3]);
        if (target == null) {
            sender.sendMessage(Component.text("Player not found (they have to be online).", NamedTextColor.RED));
            return;
        }
        if (plugin.vows().give(target, type)) {
            sender.sendMessage(Component.text("Gave " + target.getName() + " the " + type.displayName + ".",
                    NamedTextColor.GREEN));
        } else {
            sender.sendMessage(Component.text(target.getName() + " already has the " + type.displayName + ".",
                    NamedTextColor.GRAY));
        }
    }

    private void usage(CommandSender sender) {
        sender.sendMessage(Component.text("/bbv vow <kirby|ivi> set <player>  |  /bbv vow remove <player>  |  /bbv reload",
                NamedTextColor.GRAY));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        if (!sender.hasPermission("bbv.admin")) {
            return List.of();
        }
        List<String> online = Bukkit.getOnlinePlayers().stream().map(Player::getName).toList();
        if (args.length == 1) {
            return filter(List.of("vow", "reload"), args[0]);
        }
        if (args[0].equalsIgnoreCase("vow")) {
            if (args.length == 2) {
                List<String> opts = new ArrayList<>();
                for (VowType t : VowType.values()) {
                    opts.add(t.id);
                }
                opts.add("remove");
                return filter(opts, args[1]);
            }
            if (args.length == 3) {
                if (args[1].equalsIgnoreCase("remove")) {
                    return filter(online, args[2]);
                }
                if (VowType.fromId(args[1]) != null) {
                    return filter(List.of("set"), args[2]);
                }
            }
            if (args.length == 4 && VowType.fromId(args[1]) != null && args[2].equalsIgnoreCase("set")) {
                return filter(online, args[3]);
            }
        }
        return List.of();
    }

    private List<String> filter(List<String> options, String prefix) {
        String p = prefix.toLowerCase();
        return options.stream().filter(o -> o.toLowerCase().startsWith(p)).toList();
    }
}
