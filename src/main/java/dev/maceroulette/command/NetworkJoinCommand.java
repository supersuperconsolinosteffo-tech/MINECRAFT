package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.network.NetworkFrontend;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/** Player-facing /mr join fallback for the network frontend role. */
public final class NetworkJoinCommand implements CommandExecutor, TabCompleter {
    private final MaceRoulettePlugin plugin;

    public NetworkJoinCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length != 1 || !args[0].equalsIgnoreCase("join")) {
            sender.sendMessage("Usage: /mr join");
            return true;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Only players can join a Mace Roulette match.");
            return true;
        }
        NetworkFrontend frontend = plugin.networkFrontend();
        if (frontend == null) {
            player.sendMessage("Mace Roulette network entry is unavailable on this server.");
            return true;
        }
        frontend.requestEntry(player, NetworkFrontend.EntrySource.COMMAND);
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("maceroulette.play") || args.length != 1) return List.of();
        return List.of("join").stream()
                .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT)))
                .toList();
    }
}
