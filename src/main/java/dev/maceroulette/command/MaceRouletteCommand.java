package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.GameState;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

/** {@code /maceroulette} - player commands plus the administrative setup toolkit. */
public final class MaceRouletteCommand implements CommandExecutor, TabCompleter {

    private static final List<String> PLAYER_SUBCOMMANDS = List.of("help", "join", "leave", "lobby", "playagain", "menu", "info", "matches");
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("start", "forcestart", "stop", "reload",
            "setcenter", "setlobby", "setup", "buildarena", "resetarena", "buildlobby", "removelobby",
            "npc", "repair", "arenas", "skindiag");

    private final MaceRoulettePlugin plugin;

    public MaceRouletteCommand(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (sender instanceof Player player && plugin.matches() != null) {
            var instance = plugin.matches().forPlayer(player);
            if (instance != null && plugin.currentInstance() != instance) {
                instance.run(() -> onCommand(sender, command, label, args));
                return true;
            }
        }
        if (args.length == 0) {
            sendUsage(sender);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "join" -> join(sender);
            case "leave" -> leave(sender);
            case "lobby" -> returnToLobby(sender);
            case "playagain" -> playAgain(sender);
            case "menu" -> openSelector(sender);
            case "swap" -> swap(sender);
            case "start" -> start(sender);
            case "forcestart", "fs" -> forceStart(sender);
            case "stop" -> stop(sender);
            case "reload" -> reload(sender);
            case "setcenter" -> setCenter(sender);
            case "setlobby" -> setLobby(sender);
            case "sethub" -> setHub(sender);
            case "setup" -> setup(sender);
            case "buildarena" -> buildArena(sender);
            case "resetarena" -> resetArena(sender);
            case "buildlobby" -> buildLobby(sender);
            case "removelobby" -> removeLobby(sender);
            case "npc" -> npc(sender, args);
            case "repair" -> repair(sender, args);
            case "info" -> info(sender);
            case "matches" -> matches(sender);
            case "arenas" -> arenaList(sender);
            case "skindiag" -> skinDiag(sender);
            case "help" -> sendUsage(sender);
            default -> {
                sender.sendMessage(plugin.messages().prefixed("admin.unknown-subcommand", "arg", sub));
                sendUsage(sender);
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ player commands

    private void join(CommandSender sender) {
        if (sender instanceof Player denied && !denied.hasPermission("maceroulette.play")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("swap.not-participant"));
            return;
        }
        if (plugin.matches().join(player, -1) == null) {
            sender.sendMessage(plugin.messages().prefixed("join.full"));
        }
    }

    private void leave(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("swap.not-participant"));
            return;
        }
        plugin.matches().leave(player);
    }

    private void openSelector(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        if (!player.hasPermission("maceroulette.play")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return;
        }
        plugin.selectorMenu().open(player);
    }

    private void playAgain(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        if (!player.hasPermission("maceroulette.play")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return;
        }
        if (plugin.matches().playAgain(player) == null) {
            sender.sendMessage(plugin.messages().prefixed("join.full"));
        }
    }

    private void returnToLobby(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        if (!player.hasPermission("maceroulette.play")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return;
        }
        // Leaving a live match is treated as a normal forfeit/elimination before transfer.
        if (plugin.game().isQueued(player) || plugin.game().isParticipant(player)) {
            plugin.matches().leave(player);
        }
        if (plugin.proxyTransfer().isConfigured()) {
            // Tell the player before sending the transfer request; the connection may close
            // immediately after the proxy processes it.
            plugin.ui().send(player, "network.returning", "server", plugin.config().proxyLobbyServer);
            if (plugin.proxyTransfer().connectToLobby(player)) {
                return;
            }
        }
        if (plugin.lobby().isBuilt()) {
            plugin.lobby().teleport(player);
            plugin.ui().send(player, "network.local-return");
        } else {
            plugin.ui().send(player, "network.not-configured");
        }
    }

    private void swap(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            return;
        }
        plugin.swaps().requestSwap(player);
    }

    // ------------------------------------------------------------------ admin commands

    private boolean requireAdmin(CommandSender sender, String node) {
        if (sender.hasPermission("maceroulette.admin") || sender.hasPermission("maceroulette.admin." + node)) {
            return true;
        }
        sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
        return false;
    }

    private void repair(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) return;
        if (args.length != 2) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&eUsage: /mr repair <match-id>"));
            return;
        }
        try {
            int id = Integer.parseInt(args[1]);
            if (plugin.matches().retryReset(id)) {
                sender.sendMessage(dev.maceroulette.util.Text.of("&aCleanup retry queued for match #" + id + "."));
            } else {
                sender.sendMessage(dev.maceroulette.util.Text.of("&cMatch #" + id + " is not waiting on reset recovery."));
            }
        } catch (NumberFormatException ex) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&cMatch ID must be a positive number."));
        }
    }

    private void npc(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) return;
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        if (args.length < 2) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&eUsage: /mr npc <bind|unbind>"));
            return;
        }
        String result = switch (args[1].toLowerCase(Locale.ROOT)) {
            case "bind" -> plugin.citizensIntegration().bindSelected(player);
            case "unbind" -> plugin.citizensIntegration().unbindSelected(player);
            default -> "Usage: /mr npc <bind|unbind>";
        };
        sender.sendMessage(dev.maceroulette.util.Text.of("&b[ Mace Roulette ] &7" + result));
    }

    private void start(CommandSender sender) {
        if (!requireAdmin(sender, "start")) {
            return;
        }
        if (plugin.game().start(sender)) {
            sender.sendMessage(plugin.messages().prefixed("admin.started"));
        }
    }

    /**
     * {@code /maceroulette forcestart} - starts the match with fewer players than
     * {@code match.min-players} requires. Still needs two players and never exceeds the maximum;
     * the game itself refuses the start and explains why.
     */
    private void forceStart(CommandSender sender) {
        if (!requireAdmin(sender, "forcestart")) {
            return;
        }
        int queueSizeWhenStarted = plugin.game().queue().size();
        if (plugin.game().forceStart(sender)) {
            sender.sendMessage(plugin.messages().prefixed("admin.force-started",
                    "current", String.valueOf(queueSizeWhenStarted),
                    "min", String.valueOf(plugin.config().minPlayers)));
        }
    }

    private void stop(CommandSender sender) {
        if (!requireAdmin(sender, "stop")) {
            return;
        }
        plugin.game().stop("match.cancelled");
        sender.sendMessage(plugin.messages().prefixed("admin.stopped"));
    }

    private void reload(CommandSender sender) {
        if (!requireAdmin(sender, "reload")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        plugin.reloadEverything();
        sender.sendMessage(plugin.messages().prefixed("admin.reload-ok"));
    }

    private void setCenter(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        Location location = player.getLocation();
        int floorY = location.getBlockY() - 1;
        plugin.getConfig().set("arena.world", location.getWorld().getName());
        plugin.getConfig().set("arena.center.x", location.getBlockX() + 0.5);
        plugin.getConfig().set("arena.center.y", (double) floorY);
        plugin.getConfig().set("arena.center.z", location.getBlockZ() + 0.5);
        plugin.saveConfig();
        plugin.reloadEverything();
        sender.sendMessage(plugin.messages().prefixed("admin.setcenter",
                "x", String.valueOf(location.getBlockX() + 0.5),
                "y", String.valueOf(floorY),
                "z", String.valueOf(location.getBlockZ() + 0.5),
                "world", location.getWorld().getName()));
    }

    private void setLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        Location location = player.getLocation();
        plugin.getConfig().set("lobby.world", location.getWorld().getName());
        plugin.getConfig().set("lobby.x", location.getBlockX() + 0.5);
        plugin.getConfig().set("lobby.y", (double) location.getBlockY());
        plugin.getConfig().set("lobby.z", location.getBlockZ() + 0.5);
        plugin.getConfig().set("lobby.yaw", (double) location.getYaw());
        plugin.getConfig().set("lobby.pitch", (double) location.getPitch());
        plugin.saveConfig();
        plugin.reloadEverything();
        sender.sendMessage(plugin.messages().prefixed("admin.setlobby"));
    }

    private void setHub(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) return;
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("admin.sethub-player-only"));
            return;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null || Bukkit.getWorld(location.getWorld().getUID()) == null) {
            sender.sendMessage(plugin.messages().prefixed("admin.sethub-invalid-world"));
            return;
        }
        plugin.getConfig().set("hub.world", location.getWorld().getName());
        plugin.getConfig().set("hub.x", location.getX());
        plugin.getConfig().set("hub.y", location.getY());
        plugin.getConfig().set("hub.z", location.getZ());
        plugin.getConfig().set("hub.yaw", (double) location.getYaw());
        plugin.getConfig().set("hub.pitch", (double) location.getPitch());
        plugin.saveConfig();
        sender.sendMessage(plugin.messages().prefixed("admin.sethub",
                "world", location.getWorld().getName(), "x", String.format(Locale.ROOT, "%.2f", location.getX()),
                "y", String.format(Locale.ROOT, "%.2f", location.getY()),
                "z", String.format(Locale.ROOT, "%.2f", location.getZ())));
    }

    private void setup(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        ConfigModel cfg = plugin.config();
        boolean arenaOk = plugin.arena().build(cfg.startingRadius);
        boolean lobbyOk = cfg.buildLobby
                ? (cfg.buildCentralLobby ? plugin.lobby().build() : plugin.lobby().buildWaitingArea())
                : plugin.lobby().isBuilt();
        if (!arenaOk) {
            sender.sendMessage(plugin.messages().prefixed("error.no-world", "world", cfg.arenaWorld));
            return;
        }
        org.bukkit.World lobbyWorld = Bukkit.getWorld(cfg.lobbyWorld);
        if (lobbyWorld != null) {
            lobbyWorld.setSpawnLocation((int) Math.floor(cfg.lobbyX), (int) Math.floor(cfg.lobbyY),
                    (int) Math.floor(cfg.lobbyZ));
        }
        sender.sendMessage(plugin.messages().prefixed("admin.setup"));
        sender.sendMessage(plugin.messages().prefixed("admin.arena-built",
                "radius", String.format("%.0f", cfg.startingRadius)));
        if (lobbyOk) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-built"));
        }
    }

    private void buildArena(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        ConfigModel cfg = plugin.config();
        if (plugin.arena().build(cfg.startingRadius)) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-built",
                    "radius", String.format("%.0f", cfg.startingRadius)));
        } else {
            sender.sendMessage(plugin.messages().prefixed("error.no-world", "world", cfg.arenaWorld));
        }
    }

    private void resetArena(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        plugin.arena().restore();
        sender.sendMessage(plugin.messages().prefixed("admin.arena-reset"));
    }

    private void buildLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        if (!plugin.config().buildLobby) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-disabled"));
            return;
        }
        if (plugin.lobby().build()) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-built"));
        } else {
            sender.sendMessage(plugin.messages().prefixed("error.no-world",
                    "world", plugin.config().lobbyWorld));
        }
    }

    private void removeLobby(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) {
            return;
        }
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return;
        }
        plugin.lobby().remove();
        sender.sendMessage(plugin.messages().prefixed("admin.arena-reset"));
    }

    // ------------------------------------------------------------------ info

    /**
     * Explains, per clone, whether the clients received a real skin or a fallback default - and
     * which default. This is the command to run when two players "look different on one screen":
     * a screenshot cannot tell a missing texture from a different one, this can.
     */
    private void skinDiag(CommandSender sender) {
        if (!requireAdmin(sender, "skindiag")) {
            return;
        }
        sender.sendMessage(plugin.messages().component("info.header"));
        sender.sendMessage(dev.maceroulette.util.Text.of("&eHow a client paints a player:"));
        sender.sendMessage(dev.maceroulette.util.Text.of(
                "&7  signed textures on the profile &8-> &7the real skin"));
        sender.sendMessage(dev.maceroulette.util.Text.of(
                "&7  no textures at all &8-> &7the client's own default for that UUID"));
        sender.sendMessage(dev.maceroulette.util.Text.of(
                "&7  (vanilla picks it by uuid.hashCode() & 1: alex if odd, else steve)"));
        for (String line : plugin.clones().skinReport()) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&f" + line));
        }
    }

    private void matches(CommandSender sender) {
        sender.sendMessage(dev.maceroulette.util.Text.of("&b&lMace Roulette matches"));
        for (var instance : plugin.matches().instances()) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&7#" + instance.id() + " &f"
                    + instance.game().state() + " &8| &f" + instance.members().size() + "/"
                    + instance.config().maxPlayers + (instance.resetting() ? " &c(RESET BARRIER)" : "")));
        }
    }

    private void arenaList(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) return;
        sender.sendMessage(dev.maceroulette.util.Text.of("&b&lMace Roulette arena regions"));
        for (var instance : plugin.matches().instances()) {
            var config = instance.config();
            sender.sendMessage(dev.maceroulette.util.Text.of("&7#" + instance.id() + " &f"
                    + config.arenaWorld + " &8center &f" + String.format(Locale.ROOT, "%.1f %.1f %.1f",
                    config.centerX, config.centerY, config.centerZ) + " &8| &f" + instance.game().state()));
        }
    }

    private void info(CommandSender sender) {
        ConfigModel cfg = plugin.config();
        var game = plugin.game();
        sender.sendMessage(plugin.messages().component("info.header"));
        String state = game.state().name();
        String queue = game.queue().size() + "/" + cfg.maxPlayers;
        String alive = game.session() == null ? "0" : String.valueOf(game.session().livingCount());
        String round = game.session() == null ? "0" : String.valueOf(game.session().round());
        String radius = String.format("%.0f", plugin.arena().currentRadius());
        String clones = plugin.clones().cloneCount() + " (" + plugin.clones().rendererStatus() + ")";
        String lines = plugin.messages().raw("info.lines");
        for (String line : lines.split("\\|")) {
            sender.sendMessage(dev.maceroulette.util.Text.of(
                    dev.maceroulette.config.Messages.apply(line,
                            "state", state,
                            "queue", queue,
                            "alive", alive,
                            "round", round,
                            "radius", radius,
                            "clones", clones,
                            "x", String.format("%.1f", cfg.centerX),
                            "y", String.format("%.0f", cfg.centerY),
                            "z", String.format("%.1f", cfg.centerZ),
                            "world", cfg.arenaWorld,
                            "lx", String.format("%.1f", cfg.lobbyX),
                            "ly", String.format("%.0f", cfg.lobbyY),
                            "lz", String.format("%.1f", cfg.lobbyZ),
                            "lworld", cfg.lobbyWorld)));
        }
        sender.sendMessage(plugin.messages().component("info.footer"));
        sender.sendMessage(dev.maceroulette.util.Text.of("&bInstances: &f" + plugin.matches().statusSummary()));
        if (sender instanceof Player player) {
            player.sendMessage(dev.maceroulette.util.Text.of("&8arena built: &7" + plugin.arena().isBuilt()
                    + "&8, lobby generated: &7" + plugin.lobby().isBuilt()
                    + "&8, swap used: &7" + (game.session() != null
                    && game.session().hasUsedSwap(player.getUniqueId()))));
        }
    }

    private void sendUsage(CommandSender sender) {
        sender.sendMessage(plugin.messages().component("admin.usage"));
        if (sender.hasPermission("maceroulette.admin")) {
            sender.sendMessage(dev.maceroulette.util.Text.of("&7Admin: &f"
                    + String.join(", ", ADMIN_SUBCOMMANDS)));
        }
        sender.sendMessage(dev.maceroulette.util.Text.of("&7Player: &f"
                + String.join(", ", PLAYER_SUBCOMMANDS)));
    }

    // ------------------------------------------------------------------ tab completion

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 2 && (sender.hasPermission("maceroulette.admin")
                || sender.hasPermission("maceroulette.admin.setup"))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if (args[0].equalsIgnoreCase("npc")) {
                return List.of("bind", "unbind").stream().filter(value -> value.startsWith(prefix)).toList();
            }
            if (args[0].equalsIgnoreCase("repair")) {
                return plugin.matches().instances().stream().filter(instance -> instance.resetting())
                        .map(instance -> String.valueOf(instance.id())).filter(value -> value.startsWith(prefix)).toList();
            }
        }
        if (args.length != 1) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        List<String> options = new ArrayList<>(PLAYER_SUBCOMMANDS);
        for (String admin : ADMIN_SUBCOMMANDS) {
            if (sender.hasPermission("maceroulette.admin") || sender.hasPermission(adminPermission(admin))) {
                options.add(admin);
            }
        }
        List<String> out = new ArrayList<>();
        for (String option : options) {
            if (option.startsWith(prefix)) {
                out.add(option);
            }
        }
        return out;
    }

    private static String adminPermission(String subcommand) {
        return switch (subcommand) {
            case "setup", "setcenter", "setlobby", "buildarena", "resetarena", "buildlobby",
                    "removelobby", "npc", "repair", "arenas" -> "maceroulette.admin.setup";
            default -> "maceroulette.admin." + subcommand;
        };
    }

    /** Exposed for tests: allowed states for /swap. */
    public static boolean swapAllowed(GameState state) {
        return state.isSwapAllowed();
    }
}
