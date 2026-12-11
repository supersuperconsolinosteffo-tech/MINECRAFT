package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.NetworkBackendRegistry;
import java.util.List;
import java.util.Locale;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;

/** Backend network diagnostics. NPC subcommands are owned by the frontend role only. */
public final class NetworkAdminCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBCOMMANDS = List.of("status", "matches", "match", "npc", "lobby", "playagain");
    private final MaceRoulettePlugin plugin;

    public NetworkAdminCommand(MaceRoulettePlugin plugin) { this.plugin = plugin; }

    @Override public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("playagain")
                && sender instanceof org.bukkit.entity.Player player) {
            NetworkBackendRegistry backend = plugin.networkBackend();
            if (backend == null) { player.sendMessage("Play Again is unavailable on this role."); return true; }
            String result = backend.playAgain(player.getUniqueId());
            if (result.startsWith("PLAY_AGAIN_STARTED:")) {
                player.sendMessage("Joining Mace Roulette match " + result.substring("PLAY_AGAIN_STARTED:".length()) + ".");
            } else if (result.equals("SPECTATOR_FALLBACK")) {
                player.sendMessage("No other match has room. You remain a spectator in this match.");
            } else {
                player.sendMessage("Play Again failed safely: " + result);
            }
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("lobby") && sender instanceof org.bukkit.entity.Player player) {
            NetworkBackendRegistry backend = plugin.networkBackend();
            if (backend == null) { player.sendMessage("Lobby return is unavailable on this role."); return true; }
            player.sendMessage("Requesting a safe return to the lobby...");
            plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> {
                String result = backend.requestLobbyReturn(player.getUniqueId());
                plugin.getServer().getScheduler().runTask(plugin, () -> player.sendMessage(
                        result.equals("RETURN_PENDING") ? "Returning to the lobby..."
                                : "Lobby return failed: " + result));
            });
            return true;
        }
        if (!sender.hasPermission("maceroulette.network.admin")) {
            sender.sendMessage("You do not have permission to administer the Mace Roulette network.");
            return true;
        }
        NetworkBackendRegistry backend = plugin.networkBackend();
        if (backend == null) {
            sender.sendMessage("Network backend is not active on this Paper role.");
            return true;
        }
        if (args.length == 0 || args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("Mace Roulette backend: " + (backend.isAccepting() ? "ADMITTING" : "CLOSED")
                    + " | active matches " + backend.activeMatchCount());
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "matches" -> {
                List<Integer> ids = backend.matchIds();
                sender.sendMessage("Active matches (lowest numeric ID first): "
                        + (ids.isEmpty() ? "none" : ids.toString()));
            }
            case "match" -> {
                if (args.length != 2) {
                    sender.sendMessage("Usage: /mrnetwork match <id>");
                    return true;
                }
                try {
                    int id = Integer.parseInt(args[1]);
                    NetworkBackendRegistry.EntryView view = backend.match(id).orElse(null);
                    if (view == null) sender.sendMessage("No active match with ID " + id + ".");
                    else sender.sendMessage("Match " + view.id() + " gen=" + view.generation() + " world="
                            + view.world() + " lifecycle=" + view.lifecycle() + " capacity="
                            + view.capacityUsed() + "/8 eligible=" + view.eligiblePlayers());
                } catch (NumberFormatException invalid) {
                    sender.sendMessage("Match ID must be a positive integer.");
                }
            }
            case "npc" -> sender.sendMessage("NPC administration is available only on a configured Citizens frontend.");
            default -> sender.sendMessage("Usage: /mrnetwork status | matches | match <id> | lobby | playagain | npc <bind|unbind|status>");
        }
        return true;
    }

    @Override public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("maceroulette.network.admin")) return List.of();
        if (args.length == 1) return SUBCOMMANDS.stream().filter(value -> value.startsWith(args[0].toLowerCase(Locale.ROOT))).toList();
        if (args.length == 2 && args[0].equalsIgnoreCase("npc")) return List.of("bind", "unbind", "status");
        return List.of();
    }
}
