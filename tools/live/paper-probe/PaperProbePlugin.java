package dev.maceroulette.testprobe;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.BarrierGeometry;
import dev.maceroulette.core.BlockPos;
import dev.maceroulette.core.GameState;
import dev.maceroulette.game.BlockJournal;
import dev.maceroulette.game.MatchInstance;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.plugin.java.JavaPlugin;

/** Test-only adapter that drives real plugin services and Paper events; never shipped. */
public final class PaperProbePlugin extends JavaPlugin implements CommandExecutor {
    private MaceRoulettePlugin gamePlugin;
    private volatile String result = "NOT_RUN";
    private volatile String hubCaller = "NONE";
    private int hubCallCount;
    private volatile int hubPreprocessCount;

    @Override
    public void onEnable() {
        gamePlugin = (MaceRoulettePlugin) Bukkit.getPluginManager().getPlugin("MaceRoulette");
        if (gamePlugin == null || !gamePlugin.isEnabled()) {
            throw new IllegalStateException("MaceRoulette dependency did not enable");
        }
        getCommand("mrprobe").setExecutor(this);
        getCommand("hub").setExecutor(this);
        Bukkit.getPluginManager().registerEvents(new Listener() {
            @EventHandler
            public void onPlayerCommand(PlayerCommandPreprocessEvent event) {
                if (event.getMessage().equalsIgnoreCase("/hub")) hubPreprocessCount++;
            }
        }, this);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (command.getName().equalsIgnoreCase("hub")) {
            hubCaller = sender instanceof Player ? sender.getName() : "CONSOLE";
            hubCallCount++;
            if (sender instanceof Player) sender.sendMessage("HUB_PROBE_OK");
            else sender.sendMessage("HUB_PROBE_NOT_PLAYER");
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("hub-status")) {
            sender.sendMessage("HUB_PROBE_STATUS caller=" + hubCaller + ", calls=" + hubCallCount
                    + ", preprocess=" + hubPreprocessCount);
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("membership")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            MatchInstance instance = target == null ? null : gamePlugin.matches().forPlayer(target);
            sender.sendMessage("MEMBERSHIP player=" + args[1] + ", instance="
                    + (instance == null ? "NONE" : instance.id()) + ", queued="
                    + (target != null && instance != null && instance.game().isQueued(target))
                    + ", participant=" + (target != null && instance != null && instance.game().isParticipant(target))
                    + ", eliminated=" + (target != null && instance != null && instance.game().isEliminated(target)));
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("pregenerate-setup-chunks")) {
            MatchInstance instance = gamePlugin.matches().instance(parseArenaId(args[1]));
            if (instance == null) {
                sender.sendMessage("SETUP_CHUNKS_FAILED no arena instance");
                return true;
            }
            var config = instance.config();
            org.bukkit.World world = Bukkit.getWorld(config.arenaWorld);
            if (world == null) {
                sender.sendMessage("SETUP_CHUNKS_FAILED no world");
                return true;
            }
            java.util.Set<Long> chunks = new java.util.HashSet<>();
            for (BlockPos position : BarrierGeometry.spectatorCube(
                    config.centerX, config.centerY, config.centerZ)) {
                chunks.add((((long) (position.x() >> 4)) << 32) | ((position.z() >> 4) & 0xffffffffL));
            }
            int lobbyHalfWidth = config.buildCentralLobby ? 12 : 3;
            for (BlockPos position : BarrierGeometry.waitingWalls(config.lobbyX,
                    (int) Math.floor(config.lobbyY), config.lobbyZ, lobbyHalfWidth)) {
                chunks.add((((long) (position.x() >> 4)) << 32) | ((position.z() >> 4) & 0xffffffffL));
            }
            boolean loaded = true;
            for (long packed : chunks) {
                int chunkX = (int) (packed >> 32);
                int chunkZ = (int) packed;
                loaded &= world.loadChunk(chunkX, chunkZ, true);
            }
            sender.sendMessage((loaded ? "SETUP_CHUNKS_READY" : "SETUP_CHUNKS_FAILED")
                    + " id=" + instance.id() + " chunks=" + chunks.size());
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("give-hub-mace")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            MatchInstance instance = gamePlugin.matches().primary();
            if (target == null || instance == null) {
                sender.sendMessage("hub mace probe requires an online player and primary instance");
                return true;
            }
            instance.run(() -> instance.lobby().giveHubReturnMace(target));
            sender.sendMessage("HUB_MACE_GIVEN " + target.getName());
            return true;
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("item-status")) {
            Player target = Bukkit.getPlayerExact(args[1]);
            if (target == null) {
                sender.sendMessage("ITEM_STATUS_FAILED player-not-online");
                return true;
            }
            int hubReturn = 0;
            int gameMace = 0;
            int windCharge = 0;
            int gameSwap = 0;
            int ordinaryMace = 0;
            for (org.bukkit.inventory.ItemStack item : target.getInventory().getContents()) {
                if (item == null || item.getType().isAir()) continue;
                if (gamePlugin.items().isHubReturnMace(item)) hubReturn += item.getAmount();
                else if (gamePlugin.items().isGameMace(item)) gameMace += item.getAmount();
                else if (gamePlugin.items().isGameWindCharge(item)) windCharge += item.getAmount();
                else if (gamePlugin.items().isGameSwap(item)) gameSwap += item.getAmount();
                else if (item.getType() == org.bukkit.Material.MACE) ordinaryMace += item.getAmount();
            }
            sender.sendMessage("ITEM_STATUS player=" + target.getName() + " hubReturn=" + hubReturn
                    + " gameMace=" + gameMace + " windCharge=" + windCharge + " gameSwap=" + gameSwap
                    + " ordinaryMace=" + ordinaryMace);
            return true;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("status")) {
            sender.sendMessage("PROBE_RESULT " + result);
            return true;
        }
        if (args.length != 3 || !args[0].equalsIgnoreCase("fail-reset")) {
            sender.sendMessage("Usage: /mrprobe <status|fail-reset <match-id> <online-player>>");
            return true;
        }
        final int matchId;
        try {
            matchId = Integer.parseInt(args[1]);
        } catch (NumberFormatException bad) {
            sender.sendMessage("invalid match id");
            return true;
        }
        MatchInstance instance = gamePlugin.matches().instance(matchId);
        Player admissionProbe = Bukkit.getPlayerExact(args[2]);
        if (instance == null || admissionProbe == null || !instance.game().isRunning()) {
            sender.sendMessage("match/player not ready");
            return true;
        }
        try {
            Map<Object, Object> entries = journalEntries(instance);
            Object key = Long.MAX_VALUE;
            entries.put(key, invalidEntry(instance));
            getJournal(instance).save();

            instance.run(() -> instance.game().stop("match.cancelled"));
            boolean resetState = instance.game().state() == GameState.RESETTING && instance.resetting();
            boolean rejectedDuringReset = gamePlugin.matches().joinSpecific(admissionProbe, matchId) == null;
            boolean repairCommandRan = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    "maceroulette repair " + matchId);
            boolean firstRepairStillBlocked = instance.game().state() == GameState.RESETTING;

            entries.remove(key);
            getJournal(instance).save();
            boolean retryCommandRan = Bukkit.dispatchCommand(Bukkit.getConsoleSender(),
                    "maceroulette repair " + matchId);
            boolean completeState = instance.game().state() == GameState.COMPLETE;
            boolean rejectedDuringComplete = gamePlugin.matches().joinSpecific(admissionProbe, matchId) == null;
            result = "repairing; reset=" + resetState + ", deniedReset=" + rejectedDuringReset
                    + ", retryCommand=" + repairCommandRan + ", failedRetryHeld=" + firstRepairStillBlocked
                    + ", successRetry=" + retryCommandRan + ", complete=" + completeState
                    + ", deniedComplete=" + rejectedDuringComplete;
            sender.sendMessage("PROBE_STARTED " + result);

            Bukkit.getScheduler().runTaskLater(this, () -> {
                boolean waiting = instance.game().state() == GameState.WAITING && instance.resetBarrierComplete();
                MatchInstance reopened = waiting ? gamePlugin.matches().joinSpecific(admissionProbe, matchId) : null;
                boolean reopenedOnlyAfterBarrier = reopened != null;
                if (reopened != null) gamePlugin.matches().leave(admissionProbe);
                result = "reset=" + resetState + ", deniedReset=" + rejectedDuringReset
                        + ", failedRetryHeld=" + firstRepairStillBlocked + ", complete=" + completeState
                        + ", deniedComplete=" + rejectedDuringComplete + ", waiting=" + waiting
                        + ", reopened=" + reopenedOnlyAfterBarrier;
                getLogger().info("PROBE_RESULT " + result);
                final boolean[] stable = { true };
                final int[] ticks = { 0 };
                Bukkit.getScheduler().runTaskTimer(this, task -> {
                    if (instance.game().state() != GameState.WAITING || !instance.resetBarrierComplete()) {
                        stable[0] = false;
                    }
                    if (++ticks[0] >= 210) {
                        task.cancel();
                        result += ", retryStable=" + stable[0];
                        getLogger().info("PROBE_RESULT " + result);
                    }
                }, 1L, 1L);
            }, 2L);
            return true;
        } catch (Throwable failure) {
            getLogger().log(java.util.logging.Level.SEVERE, "Paper probe failed", failure);
            result = "ERROR " + failure.getClass().getSimpleName() + ": " + failure.getMessage();
            sender.sendMessage("PROBE_ERROR " + result);
            return true;
        }
    }

    @SuppressWarnings("unchecked")
    private static int parseArenaId(String value) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ignored) {
            return -1;
        }
    }

    private static Map<Object, Object> journalEntries(MatchInstance instance) throws Exception {
        Field entriesField = BlockJournal.class.getDeclaredField("entries");
        entriesField.setAccessible(true);
        return (Map<Object, Object>) entriesField.get(getJournal(instance));
    }

    private static BlockJournal getJournal(MatchInstance instance) throws Exception {
        Field journalField = instance.arena().getClass().getDeclaredField("journal");
        journalField.setAccessible(true);
        return (BlockJournal) journalField.get(instance.arena());
    }

    private static Object invalidEntry(MatchInstance instance) throws Exception {
        Class<?> entryType = Class.forName("dev.maceroulette.game.BlockJournal$Entry");
        Constructor<?> constructor = entryType.getDeclaredConstructor(String.class,
                int.class, int.class, int.class, String.class);
        constructor.setAccessible(true);
        String world = instance.config().arenaWorld;
        int x = (int) Math.floor(instance.config().centerX) + 1;
        int y = (int) Math.floor(instance.config().centerY);
        int z = (int) Math.floor(instance.config().centerZ) + 1;
        return constructor.newInstance(world, x, y, z, "not_a_valid_minecraft_block_data");
    }
}
