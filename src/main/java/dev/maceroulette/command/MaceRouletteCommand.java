package dev.maceroulette.command;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaForceStartPolicy;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.WaitingAreaPolicy;
import dev.maceroulette.game.MatchInstance;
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

    private static final List<String> PLAYER_SUBCOMMANDS = List.of("help", "join", "leave", "lobby", "hub", "playagain", "menu", "info", "matches");
    private static final List<String> ADMIN_SUBCOMMANDS = List.of("start", "forcestart", "stop", "reload",
            "setcenter", "setlobby", "sethub", "setup", "buildarena", "resetarena", "buildlobby", "removelobby",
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
            case "hub" -> returnToInternalHub(sender);
            case "playagain" -> playAgain(sender);
            case "menu" -> openSelector(sender);
            case "swap" -> swap(sender);
            case "start" -> start(sender);
            case "forcestart", "fs" -> forceStart(sender, args);
            case "stop" -> stop(sender);
            case "reload" -> reload(sender);
            case "setcenter" -> setCenter(sender, args);
            case "setlobby" -> setLobby(sender, args);
            case "sethub" -> setHub(sender);
            case "setup" -> setup(sender, args);
            case "buildarena", "resetarena", "buildlobby", "removelobby" -> legacyRegionCommand(sender, sub);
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
        if (plugin.matches().join(player, -1) == null) sendJoinFailure(sender);
    }

    private void sendJoinFailure(CommandSender sender) {
        if (plugin.matches().selectableInstances().isEmpty()) {
            sender.sendMessage(plugin.messages().prefixed("join.no-ready-arenas"));
        } else {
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
        if (plugin.matches().playAgain(player) == null) sendJoinFailure(sender);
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
        // Queue departure returns immediately; a live participant follows the existing forfeit
        // pathway and is returned only after snapshot + arena cleanup have succeeded.
        if (plugin.matches().isQueued(player)) {
            plugin.matches().leave(player);
            return;
        }
        if (plugin.matches().isParticipant(player)) {
            plugin.matches().leave(player);
            return;
        }
        if (!plugin.returnPlayer(player)) plugin.ui().send(player, "hub.fallback-unavailable");
    }

    /** Returns a player to Mace Roulette's configured hub, distinct from the server's /hub command. */
    private void returnToInternalHub(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        if (!player.hasPermission("maceroulette.play")) {
            sender.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            return;
        }
        org.bukkit.Location hub = plugin.hubLocation();
        if (hub == null) {
            sender.sendMessage(plugin.messages().prefixed(plugin.hasConfiguredHub()
                    ? "hub.internal-unavailable" : "hub.internal-not-configured"));
            return;
        }

        var owner = plugin.matches().forPlayer(player);
        if (owner != null && owner.game().isParticipant(player)) {
            if (!owner.game().isEliminated(player)) {
                // Use the established leave/elimination lifecycle; only detach and teleport after
                // that transition has removed the player from the living roster.
                plugin.matches().leave(player);
                owner = plugin.matches().forPlayer(player);
            }
            if (owner != null && owner.game().isEliminated(player)) {
                if (!plugin.matches().returnEliminatedToHub(player)) {
                    plugin.ui().send(player, "hub.internal-return-failed");
                } else {
                    plugin.ui().send(player, "hub.internal-returned");
                }
                return;
            }
            plugin.ui().send(player, "hub.internal-return-pending");
            return;
        }
        if (owner != null && owner.game().isQueued(player)) {
            // Remove queue membership and countdown state first, then teleport to this hub rather
            // than letting the network-return item or local fallback choose another destination.
            if (!plugin.matches().leaveQueuedForExternalReturn(player)) {
                plugin.ui().send(player, "leave.not-in");
                return;
            }
            finishInternalHubReturn(player);
            return;
        }
        finishInternalHubReturn(player);
    }

    private void finishInternalHubReturn(Player player) {
        if (!plugin.teleportToConfiguredHub(player)) {
            plugin.ui().send(player, "hub.internal-return-failed");
            return;
        }
        MatchInstance home = plugin.matches().primary();
        if (home != null) home.run(() -> home.lobby().giveLobbyItems(player));
        plugin.ui().send(player, "hub.internal-returned");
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
            sender.sendMessage(dev.maceroulette.util.Text.of("&eUsage: /mr npc <create|remove> [name] [skin-name-or-uuid]"));
            return;
        }
        switch (args[1].toLowerCase(Locale.ROOT)) {
            case "create" -> {
                String name = args.length >= 3 ? args[2] : "MaceRoulette";
                String skin = args.length >= 4 ? args[3] : "Steve";
                plugin.nativeNpcManager().create(player, name, skin);
            }
            case "remove" -> plugin.nativeNpcManager().remove(player);
            default -> sender.sendMessage(dev.maceroulette.util.Text.of(
                    "&eUsage: /mr npc <create|remove> [name] [skin-name-or-uuid]"));
        }
    }

    private void start(CommandSender sender) {
        if (!requireAdmin(sender, "start")) {
            return;
        }
        if (plugin.game().start(sender)) {
            sender.sendMessage(plugin.messages().prefixed("admin.started"));
        }
    }

    /** Starts only the explicitly named arena; all checks happen before changing its countdown. */
    private void forceStart(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "forcestart")) return;
        if (args.length != 2) {
            sender.sendMessage(plugin.messages().prefixed("admin.force-arena-usage"));
            return;
        }
        final int id;
        try {
            id = Integer.parseInt(args[1]);
        } catch (NumberFormatException invalid) {
            sender.sendMessage(plugin.messages().prefixed("admin.force-arena-invalid",
                    "id", args[1]));
            return;
        }
        if (!dev.maceroulette.core.ArenaSlot.validId(id)) {
            sender.sendMessage(plugin.messages().prefixed("admin.force-arena-invalid",
                    "id", String.valueOf(id)));
            return;
        }
        var slot = plugin.matches().slot(id);
        MatchInstance instance = plugin.matches().instance(id);
        if (slot == null || instance == null) {
            sender.sendMessage(plugin.messages().prefixed("admin.force-arena-unavailable",
                    "id", String.valueOf(id)));
            return;
        }
        int eligible = (int) instance.game().queue().stream().map(Bukkit::getPlayer)
                .filter(player -> player != null && player.isOnline()).count();
        boolean available = slot.equals(instance.slot()) && slot.configured() && slot.generated()
                && instance.ready() && !instance.resetting();
        ArenaForceStartPolicy.Decision decision = ArenaForceStartPolicy.evaluate(id, instance.id(), available,
                instance.game().state(), instance.game().hasActiveSession(), eligible,
                instance.config().maxPlayers);
        switch (decision) {
            case WRONG_ARENA, UNAVAILABLE -> {
                sender.sendMessage(plugin.messages().prefixed("admin.force-arena-unavailable",
                        "id", String.valueOf(id)));
                return;
            }
            case NOT_WAITING -> {
                sender.sendMessage(plugin.messages().prefixed("admin.force-arena-not-waiting",
                        "arena", String.valueOf(id)));
                return;
            }
            case TOO_FEW -> {
                sender.sendMessage(plugin.messages().prefixed(eligible == 0
                                ? "admin.force-arena-empty" : "admin.force-arena-needs-two",
                        "arena", String.valueOf(id),
                        "min", String.valueOf(dev.maceroulette.core.StartPolicy.FORCE_MINIMUM),
                        "current", String.valueOf(eligible)));
                return;
            }
            case TOO_MANY -> {
                sender.sendMessage(plugin.messages().prefixed("admin.force-arena-too-many",
                        "arena", String.valueOf(id), "max", String.valueOf(instance.config().maxPlayers),
                        "current", String.valueOf(eligible)));
                return;
            }
            case START -> { }
        }
        instance.run(() -> {
            if (instance.game().forceStart(sender)) {
                sender.sendMessage(plugin.messages().prefixed("admin.force-started-arena",
                        "arena", String.valueOf(id),
                        "current", String.valueOf(instance.game().session() == null ? 0
                                : instance.game().session().participantCount()),
                        "min", String.valueOf(instance.config().minPlayers)));
            }
        });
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

    private void setCenter(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) return;
        if (!requireIdleSetup(sender)) return;
        Integer id = arenaId(sender, args, "setcenter");
        if (id == null) return;
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null || Bukkit.getWorld(location.getWorld().getUID()) == null) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-world-invalid", "id", String.valueOf(id)));
            return;
        }
        int floorY = location.getBlockY() - 1;
        var slot = plugin.matches().slot(id).withCenter(location.getWorld().getName(),
                location.getBlockX() + 0.5, floorY, location.getBlockZ() + 0.5);
        plugin.matches().saveSlot(slot);
        plugin.reloadEverything();
        sender.sendMessage(plugin.messages().prefixed("admin.setcenter",
                "id", String.valueOf(id), "x", String.valueOf(location.getBlockX() + 0.5),
                "y", String.valueOf(floorY), "z", String.valueOf(location.getBlockZ() + 0.5),
                "world", location.getWorld().getName()));
    }

    private void setLobby(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) return;
        if (!requireIdleSetup(sender)) return;
        Integer id = arenaId(sender, args, "setlobby");
        if (id == null) return;
        if (!(sender instanceof Player player)) {
            sender.sendMessage(plugin.messages().prefixed("network.player-only"));
            return;
        }
        Location location = player.getLocation();
        if (location.getWorld() == null || Bukkit.getWorld(location.getWorld().getUID()) == null) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-world-invalid", "id", String.valueOf(id)));
            return;
        }
        var slot = plugin.matches().slot(id).withLobby(location.getWorld().getName(),
                location.getX(), location.getY(), location.getZ(), location.getYaw(), location.getPitch());
        plugin.matches().saveSlot(slot);
        plugin.reloadEverything();
        sender.sendMessage(plugin.messages().prefixed("admin.setlobby-slot", "id", String.valueOf(id),
                "world", location.getWorld().getName(), "x", String.format(Locale.ROOT, "%.2f", location.getX()),
                "y", String.format(Locale.ROOT, "%.2f", location.getY()),
                "z", String.format(Locale.ROOT, "%.2f", location.getZ())));
    }

    private boolean requireIdleSetup(CommandSender sender) {
        if (plugin.matches().anyMatchBusy()) {
            sender.sendMessage(plugin.messages().prefixed("admin.setup-busy"));
            return false;
        }
        return true;
    }

    private Integer arenaId(CommandSender sender, String[] args, String commandName) {
        if (args.length != 2) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-id-usage", "command", commandName));
            return null;
        }
        try {
            int id = Integer.parseInt(args[1]);
            if (id < 1 || id > 8) throw new NumberFormatException();
            return id;
        } catch (NumberFormatException invalid) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-id-invalid", "id", args[1]));
            return null;
        }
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

    private void setup(CommandSender sender, String[] args) {
        if (!requireAdmin(sender, "setup")) return;
        if (!requireIdleSetup(sender)) return;
        Integer id = arenaId(sender, args, "setup");
        if (id == null) return;
        var slot = plugin.matches().slot(id);
        if (slot == null || !slot.configured()) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-incomplete", "id", String.valueOf(id)));
            return;
        }
        if (Bukkit.getWorld(slot.world()) == null || Bukkit.getWorld(slot.lobbyWorld()) == null) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-world-invalid", "id", String.valueOf(id)));
            return;
        }
        if (WaitingAreaPolicy.choose(plugin.configManager().model().buildLobby,
                plugin.configManager().model().buildCentralLobby) == WaitingAreaPolicy.BuildMode.DISABLED) {
            sender.sendMessage(plugin.messages().prefixed("admin.lobby-disabled"));
            return; // a slot is not selectable without its independently generated waiting area
        }
        var overlap = plugin.matches().overlapConflict(slot);
        if (overlap.isPresent()) {
            var conflict = overlap.get();
            if (conflict.type() == dev.maceroulette.core.ArenaRegionPolicy.ConflictType.OWN_ARENA_AND_WAITING_LOBBY) {
                sender.sendMessage(plugin.messages().prefixed("admin.arena-lobby-too-close",
                        "id", String.valueOf(id),
                        "distance", String.format(Locale.ROOT, "%.1f", conflict.requiredDistance()),
                        "actual", String.format(Locale.ROOT, "%.1f", conflict.actualDistance())));
            } else {
                sender.sendMessage(plugin.messages().prefixed("admin.arena-overlap", "id", String.valueOf(id),
                        "other", String.valueOf(conflict.slotId())));
            }
            return; // validation runs before any journaled block is changed
        }
        var boundaryConflict = plugin.matches().spectatorBoundaryConflict(id);
        if (boundaryConflict.isPresent()) {
            var conflict = boundaryConflict.get();
            String region = switch (conflict.regionKind()) {
                case OWN_WAITING_AREA -> "this slot's waiting area";
                case OTHER_ARENA -> "arena";
                case OTHER_WAITING_AREA -> "waiting area";
            };
            sender.sendMessage(plugin.messages().prefixed("admin.boundary-overlap", "id", String.valueOf(id),
                    "other", String.valueOf(conflict.slotId()), "region", region));
            return;
        }
        MatchInstance selected = plugin.matches().saveSlot(slot.withGenerated(false));
        final boolean[] arenaOk = {false};
        final boolean[] lobbyOk = {false};
        final boolean[] barrierOk = {false};
        final boolean[] boundarySpaceOk = {false};
        try {
            selected.run(() -> {
                boundarySpaceOk[0] = selected.boundaries().canInstallSpectatorBoundary();
                if (!boundarySpaceOk[0] || !selected.boundaries().restoreAll()) return;
                selected.arena().restore();
                if (!selected.arena().isRestored()) return;
                selected.lobby().remove();
                if (!selected.lobby().isRestored()) return;
                arenaOk[0] = selected.arena().build(selected.config().startingRadius);
                if (!arenaOk[0]) return;
                lobbyOk[0] = switch (WaitingAreaPolicy.choose(selected.config().buildLobby,
                        selected.config().buildCentralLobby)) {
                    case DISABLED -> false;
                    case COMPACT_PAD -> selected.lobby().buildWaitingArea();
                    case FULL_PLAZA -> selected.lobby().build();
                };
                if (!lobbyOk[0]) {
                    selected.arena().restore();
                    return;
                }
                barrierOk[0] = selected.boundaries().installWaitingBarrier();
                if (!barrierOk[0]) {
                    selected.boundaries().restoreAll();
                    selected.lobby().remove();
                    selected.arena().restore();
                }
            });
        } catch (Throwable failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "[arenas] Setup failed for slot #" + id + "; preserving journals for safe recovery.", failure);
            sender.sendMessage(plugin.messages().prefixed("admin.arena-setup-failed", "id", String.valueOf(id)));
            return;
        }
        if (!boundarySpaceOk[0]) {
            sender.sendMessage(plugin.messages().prefixed("admin.boundary-unavailable", "id", String.valueOf(id)));
            return;
        }
        if (!arenaOk[0] || !lobbyOk[0] || !barrierOk[0]) {
            sender.sendMessage(plugin.messages().prefixed("admin.arena-setup-failed", "id", String.valueOf(id)));
            return;
        }
        try {
            if (!plugin.matches().markGenerated(id) || !selected.ready()) {
                plugin.matches().saveSlot(slot.withGenerated(false));
                sender.sendMessage(plugin.messages().prefixed("admin.arena-setup-failed", "id", String.valueOf(id)));
                return;
            }
        } catch (Throwable failure) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE,
                    "[arenas] Could not persist ready state for slot #" + id + "; it remains unavailable.", failure);
            sender.sendMessage(plugin.messages().prefixed("admin.arena-setup-failed", "id", String.valueOf(id)));
            return;
        }
        sender.sendMessage(plugin.messages().prefixed("admin.arena-setup-complete", "id", String.valueOf(id),
                "world", slot.world(), "x", String.format(Locale.ROOT, "%.1f", slot.centerX()),
                "y", String.format(Locale.ROOT, "%.0f", slot.centerY()),
                "z", String.format(Locale.ROOT, "%.1f", slot.centerZ())));
    }

    private void legacyRegionCommand(CommandSender sender, String oldCommand) {
        if (!requireAdmin(sender, "setup")) return;
        sender.sendMessage(dev.maceroulette.util.Text.of("&e/mr " + oldCommand
                + " no longer targets an implicit/default region. Configure a slot with "
                + "&f/mr setcenter <id>&e, &f/mr setlobby <id>&e, then &f/mr setup <id>&e."));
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
        sender.sendMessage(dev.maceroulette.util.Text.of("&b&lMace Roulette arena matches"));
        for (var slot : plugin.matches().slots()) {
            var instance = plugin.matches().instance(slot.id());
            String readiness = !slot.configured() ? "UNCONFIGURED"
                    : !slot.generated() ? "SETUP REQUIRED"
                    : instance == null ? "RUNTIME NOT LOADED"
                    : instance.resetting() ? "RESETTING"
                    : !instance.ready() ? "UNAVAILABLE"
                    : instance.game().state().name();
            int queued = instance == null ? 0 : instance.game().queue().size();
            int capacity = instance == null ? plugin.configManager().model().maxPlayers : instance.config().maxPlayers;
            sender.sendMessage(dev.maceroulette.util.Text.of("&7#" + slot.id() + " &f" + readiness
                    + " &8| &f" + queued + "/" + capacity));
        }
    }

    private void arenaList(CommandSender sender) {
        if (!requireAdmin(sender, "setup")) return;
        sender.sendMessage(dev.maceroulette.util.Text.of("&b&lManually configured arenas (1-8)"));
        for (var slot : plugin.matches().slots()) {
            var instance = plugin.matches().instance(slot.id());
            String state = !slot.centerConfigured() && !slot.lobbyConfigured() ? "UNCONFIGURED"
                    : !slot.configured() ? "INCOMPLETE"
                    : !slot.generated() ? "SETUP REQUIRED"
                    : instance != null && instance.ready() ? "READY" : "UNAVAILABLE";
            sender.sendMessage(dev.maceroulette.util.Text.of("&7#" + slot.id() + " &f" + state
                    + (slot.centerConfigured() ? " &8arena &f" + slot.world() + " "
                    + String.format(Locale.ROOT, "%.1f %.1f %.1f", slot.centerX(), slot.centerY(), slot.centerZ()) : "")
                    + (slot.lobbyConfigured() ? " &8lobby &f" + slot.lobbyWorld() + " "
                    + String.format(Locale.ROOT, "%.1f %.1f %.1f yaw %.1f pitch %.1f", slot.lobbyX(),
                    slot.lobbyY(), slot.lobbyZ(), slot.lobbyYaw(), slot.lobbyPitch()) : "")));
        }
    }

    private void info(CommandSender sender) {
        MatchInstance active = plugin.currentInstance() == null
                ? plugin.matches().primary() : plugin.currentInstance();
        var slot = active == null ? null : plugin.matches().slot(active.id());
        if (slot == null || !slot.configured()) {
            sender.sendMessage(plugin.messages().component("info.header"));
            sender.sendMessage(dev.maceroulette.util.Text.of("&7Arena slot &f#"
                    + (active == null ? 1 : active.id())
                    + " &cis UNCONFIGURED. Use /mr setcenter <id>, /mr setlobby <id>, then /mr setup <id>."));
            sender.sendMessage(plugin.messages().component("info.footer"));
            return;
        }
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
                || sender.hasPermission("maceroulette.admin.setup")
                || sender.hasPermission("maceroulette.admin.forcestart"))) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            if (args[0].equalsIgnoreCase("forcestart") || args[0].equalsIgnoreCase("fs")) {
                return plugin.matches().slots().stream().filter(slot -> slot.ready())
                        .map(slot -> String.valueOf(slot.id())).filter(value -> value.startsWith(prefix)).toList();
            }
            if (args[0].equalsIgnoreCase("setcenter") || args[0].equalsIgnoreCase("setlobby")
                    || args[0].equalsIgnoreCase("setup")) {
                return java.util.stream.IntStream.rangeClosed(1, 8).mapToObj(String::valueOf)
                        .filter(value -> value.startsWith(prefix)).toList();
            }
            if (args[0].equalsIgnoreCase("npc")) {
                return List.of("create", "remove").stream().filter(value -> value.startsWith(prefix)).toList();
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
            case "setup", "setcenter", "setlobby", "sethub", "buildarena", "resetarena", "buildlobby",
                    "removelobby", "npc", "repair", "arenas" -> "maceroulette.admin.setup";
            default -> "maceroulette.admin." + subcommand;
        };
    }

    /** Exposed for tests: allowed states for /swap. */
    public static boolean swapAllowed(GameState state) {
        return state.isSwapAllowed();
    }
}
