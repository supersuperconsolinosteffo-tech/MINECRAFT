package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.network.NetworkFrontend;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

/** /mrnetwork NPC binding commands for a Citizens frontend Paper role. */
public final class NetworkFrontendCommand implements CommandExecutor, TabCompleter {
    private final MaceRoulettePlugin plugin;
    public NetworkFrontendCommand(MaceRoulettePlugin plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!sender.hasPermission("maceroulette.network.admin")) {
            sender.sendMessage("You do not have permission to administer the Mace Roulette frontend.");
            return true;
        }
        NetworkFrontend frontend = plugin.networkFrontend();
        if (frontend == null) {
            sender.sendMessage("Citizens frontend is not active on this server.");
            return true;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("npc")) {
            if (args.length == 2 && args[1].equalsIgnoreCase("status")) {
                sender.sendMessage("Mace Roulette NPC: " + frontend.status());
                return true;
            }
            if (args.length == 2 && args[1].equalsIgnoreCase("unbind")) {
                try { frontend.unbind(); sender.sendMessage("Mace Roulette Citizens binding removed."); }
                catch (Exception failure) { sender.sendMessage("Could not safely remove the NPC binding."); }
                return true;
            }
            if (args.length == 3 && args[1].equalsIgnoreCase("bind")) {
                try {
                    int id = Integer.parseInt(args[2]);
                    frontend.bind(id);
                    sender.sendMessage("Bound Citizens NPC ID " + id + " with verified UUID.");
                } catch (NumberFormatException invalid) {
                    sender.sendMessage("NPC ID must be a non-negative integer.");
                } catch (Exception failure) {
                    sender.sendMessage("Could not bind that Citizens NPC: " + failure.getMessage());
                }
                return true;
            }
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("Mace Roulette frontend: " + frontend.status());
            return true;
        }
        sender.sendMessage("Usage: /mrnetwork status | npc bind <citizens-id> | npc unbind | npc status");
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("maceroulette.network.admin")) return List.of();
        if (args.length == 1) return List.of("status", "npc").stream()
                .filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && args[0].equalsIgnoreCase("npc")) return List.of("bind", "unbind", "status");
        return List.of();
    }
}
