package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** {@code /swap} - the once-per-match position exchange with the mirrored clone. */
public final class SwapCommand implements CommandExecutor {

    private final MaceRoulettePlugin plugin;

    public SwapCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command,
                             String label, String[] args) {
        if (sender instanceof Player scopedPlayer && plugin.matches() != null) {
            var instance = plugin.matches().forPlayer(scopedPlayer);
            if (instance != null && plugin.currentInstance() != instance) {
                instance.run(() -> onCommand(sender, command, label, args));
                return true;
            }
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("swap.not-participant"));
            return true;
        }
        if (!player.hasPermission("maceroulette.swap")) {
            plugin.ui().send(player, "admin.no-permission");
            return true;
        }
        plugin.swaps().requestSwap(player);
        return true;
    }
}
