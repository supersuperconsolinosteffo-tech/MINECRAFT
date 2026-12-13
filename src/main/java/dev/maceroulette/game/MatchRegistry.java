package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.MatchAllocationPolicy;
import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.entity.Player;

/** Ordered match ownership, player membership, allocation and process-wide lifecycle coordinator. */
public final class MatchRegistry {
    private final MaceRoulettePlugin plugin;
    private final Map<Integer, MatchInstance> instances = new LinkedHashMap<>();
    private final Map<UUID, MatchInstance> membership = new LinkedHashMap<>();
    private final Map<UUID, Integer> lastCompletedInstance = new LinkedHashMap<>();
    private int nextId = 1;

    public MatchRegistry(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    public void initialize() {
        recoverStaleInstanceJournals();
        int nextSafeId = nextId;
        nextId = 1; // the configured primary instance retains the legacy journal names
        create(plugin.configManager().model(), 0.0, 0.0);
        nextId = Math.max(nextId, nextSafeId);
    }

    /** Restore any regions left by dynamically allocated instances during a prior process lifetime. */
    private void recoverStaleInstanceJournals() {
        File folder = plugin.getDataFolder();
        File[] files = folder.listFiles();
        if (files == null) return;
        int highestSeen = 1;
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "(?:arena|lobby)-journal-match-(\\d+)\\.yml");
        for (File file : files) {
            java.util.regex.Matcher matcher = pattern.matcher(file.getName());
            if (!matcher.matches()) continue;
            int id;
            try { id = Integer.parseInt(matcher.group(1)); }
            catch (NumberFormatException ignored) { continue; }
            highestSeen = Math.max(highestSeen, id);
            BlockJournal journal = BlockJournal.load(file, plugin.getLogger());
            if (journal.isEmpty()) continue;
            int restored = journal.restore();
            journal.save();
            plugin.getLogger().info("[matches] Recovered " + restored + " stale block(s) from match #" + id
                    + (journal.isEmpty() ? "." : "; unresolved journal entries were retained."));
            if (journal.isEmpty()) {
                File flag = new File(folder, "lobby-built-match-" + id + ".flag");
                if (flag.exists() && !flag.delete()) {
                    plugin.getLogger().warning("[matches] Could not remove stale lobby marker " + flag.getName());
                }
            }
        }
        nextId = highestSeen + 1;
    }

    private MatchInstance create(ConfigModel base, double dx, double dz) {
        int id = nextId++;
        MatchInstance match = new MatchInstance(plugin, id, base, dx, dz);
        instances.put(id, match);
        plugin.getLogger().info("[matches] Prepared instance #" + id + " at "
                + match.config().arenaWorld + " " + match.config().centerX + "/" + match.config().centerZ);
        return match;
    }

    public MatchInstance primary() {
        return instances.values().stream().findFirst().orElse(null);
    }

    public List<MatchInstance> instances() {
        return List.copyOf(instances.values());
    }

    public MatchInstance instance(int id) {
        return instances.get(id);
    }

    public boolean retryReset(int id) {
        MatchInstance instance = instances.get(id);
        if (instance == null || !instance.resetting()) return false;
        instance.run(() -> instance.game().retryCleanup());
        return true;
    }

    public MatchInstance forPlayer(UUID uuid) {
        return membership.get(uuid);
    }

    public MatchInstance forPlayer(Player player) {
        return forPlayer(player.getUniqueId());
    }

    public boolean sameMatch(Player first, Player second) {
        MatchInstance a = forPlayer(first);
        return a != null && a == forPlayer(second);
    }

    public boolean isQueued(Player player) {
        MatchInstance instance = forPlayer(player);
        return instance != null && instance.game().isQueued(player);
    }

    public boolean isParticipant(Player player) {
        MatchInstance instance = forPlayer(player);
        return instance != null && instance.game().isParticipant(player);
    }

    public void leave(Player player) {
        MatchInstance instance = forPlayer(player);
        if (instance == null) instance = primary();
        if (instance != null) {
            MatchInstance target = instance;
            target.run(() -> target.game().leave(player));
            if (!target.game().isQueued(player) && !target.game().isParticipant(player)) {
                membership.remove(player.getUniqueId(), target);
            }
        }
    }

    /** Called on the Paper main thread; synchronized as an invariant against future async callers. */
    public synchronized MatchInstance join(Player player, int excludedInstanceId) {
        return allocate(player, excludedInstanceId, true);
    }

    private MatchInstance allocate(Player player, int excludedInstanceId, boolean allowCreate) {
        UUID uuid = player.getUniqueId();
        MatchInstance already = membership.get(uuid);
        if (already != null) {
            already.run(() -> already.game().join(player));
            return already;
        }
        java.util.List<MatchAllocationPolicy.Candidate> candidates = instances.values().stream()
                .map(instance -> MatchAllocationPolicy.snapshot(instance.id(), instance.game().state(),
                        instance.game().queue().size(), instance.config().maxPlayers,
                        instance.game().session() != null, instance.resetBarrierComplete()))
                .toList();
        int selectedId = MatchAllocationPolicy.choose(candidates, excludedInstanceId).orElse(-1);
        MatchInstance chosen = instances.get(selectedId);
        if (chosen == null) {
            // A cleanup barrier is a hard allocation stop: wait for it to finish instead of
            // replacing a runtime whose arena/player restoration is still in flight.
            if (instances.values().stream().anyMatch(MatchInstance::resetting) || !allowCreate) return null;
            ConfigModel base = plugin.configManager().model();
            if (instances.size() >= base.maxInstances) {
                return null;
            }
            double spacing = Math.max(160.0, base.startingRadius * 4.0 + 64.0);
            int slot = nextId - 1;
            int columns = Math.max(1, (int) Math.ceil(Math.sqrt(base.maxInstances)));
            int col = slot % columns;
            int row = slot / columns;
            double dx = (col + 1) * spacing;
            double dz = row * spacing;
            chosen = create(base, dx, dz);
        }
        MatchInstance target = chosen;
        target.run(() -> target.game().join(player));
        if (target.game().isQueued(player) || target.game().isParticipant(player)) {
            membership.put(uuid, target);
            return target;
        }
        return null;
    }

    public synchronized MatchInstance joinSpecific(Player player, int instanceId) {
        if (membership.containsKey(player.getUniqueId())) return null;
        MatchInstance target = instances.get(instanceId);
        if (target == null) return null;
        MatchAllocationPolicy.Candidate candidate = MatchAllocationPolicy.snapshot(target.id(),
                target.game().state(), target.game().queue().size(), target.config().maxPlayers,
                target.game().session() != null, target.resetBarrierComplete());
        if (!MatchAllocationPolicy.eligible(candidate, -1)) return null;
        target.run(() -> target.game().join(player));
        if (target.game().isQueued(player) || target.game().isParticipant(player)) {
            membership.put(player.getUniqueId(), target);
            return target;
        }
        return null;
    }

    public synchronized void recordMembership(MatchInstance instance, UUID uuid) {
        MatchInstance current = membership.get(uuid);
        if (current == null || current == instance) {
            membership.put(uuid, instance);
        }
    }

    public synchronized void rememberCompleted(MatchInstance instance, Set<UUID> players) {
        for (UUID uuid : players) lastCompletedInstance.put(uuid, instance.id());
    }

    public synchronized MatchInstance playAgain(Player player) {
        if (membership.containsKey(player.getUniqueId())) return null;
        int excluded = lastCompletedInstance.getOrDefault(player.getUniqueId(), -1);
        MatchInstance chosen = allocate(player, excluded, false);
        // If there is no eligible alternative, reuse the source only after it has passed reset.
        if (chosen == null && excluded > 0) chosen = allocate(player, -1, false);
        // Only scale out after trying a safe source fallback.
        if (chosen == null) chosen = allocate(player, excluded, true);
        if (chosen != null) lastCompletedInstance.remove(player.getUniqueId());
        return chosen;
    }

    public synchronized void clearMembership(MatchInstance instance) {
        membership.entrySet().removeIf(entry -> entry.getValue() == instance);
    }

    public void handleJoin(Player player) {
        MatchInstance instance = forPlayer(player);
        if (instance != null) {
            instance.run(() -> instance.game().handleJoin(player));
            return;
        }
        for (MatchInstance candidate : instances.values()) {
            if (candidate.playerStates().has(player.getUniqueId())) {
                candidate.run(() -> candidate.game().handleJoin(player));
                return;
            }
        }
        MatchInstance home = primary();
        if (home != null) {
            PlayerStateManager.PendingSnapshot pending = PlayerStateManager.findPending(
                    plugin.getDataFolder(), player.getUniqueId(), plugin.getLogger());
            if (pending != null) {
                home.run(() -> {
                    if (!home.playerStates().adopt(player.getUniqueId(), pending)) {
                        plugin.getLogger().severe("[player-state] Could not migrate pending snapshot for "
                                + player.getName() + "; restoring it from memory and retaining its source file.");
                    }
                    home.game().handleJoin(player);
                });
            } else {
                home.run(() -> home.game().handleJoin(player));
            }
        }
    }

    public void handleQuit(Player player) {
        MatchInstance instance = forPlayer(player);
        if (instance != null) {
            instance.run(() -> instance.game().handleQuit(player));
            if (!instance.game().isQueued(player) && !instance.game().isParticipant(player)) {
                membership.remove(player.getUniqueId(), instance);
            }
            return;
        }
        MatchInstance home = primary();
        if (home != null) {
            home.run(() -> home.game().handleQuit(player));
        }
    }

    public void tick() {
        for (MatchInstance instance : List.copyOf(instances.values())) {
            instance.tick();
        }
    }

    public void shutdown() {
        for (MatchInstance instance : instances.values()) {
            try {
                instance.shutdown();
            } catch (Throwable failure) {
                plugin.getLogger().log(java.util.logging.Level.SEVERE,
                        "[shutdown] Failed to stop match #" + instance.id(), failure);
            }
        }
        membership.clear();
    }

    public boolean anyMatchRunning() {
        for (MatchInstance instance : instances.values()) {
            if (instance.game().isRunning()) return true;
        }
        return false;
    }

    /** True if changing generated world regions would interfere with a queue or live match. */
    public boolean anyMatchBusy() {
        for (MatchInstance instance : instances.values()) {
            if (instance.game().isRunning() || !instance.game().queue().isEmpty()
                    || instance.resetting()) return true;
        }
        return false;
    }

    public boolean isInsideAnyArena(org.bukkit.Location location, boolean columns) {
        for (MatchInstance instance : instances.values()) {
            final boolean[] inside = {false};
            instance.run(() -> inside[0] = columns
                    ? instance.arena().isInsideArenaColumns(location)
                    : instance.arena().isInsideArena(location));
            if (inside[0]) return true;
        }
        return false;
    }

    public boolean hasGameItem(org.bukkit.inventory.ItemStack stack) {
        for (MatchInstance instance : instances.values()) {
            if (instance.items().isGameItem(stack)) return true;
        }
        return false;
    }

    public boolean isProtected(org.bukkit.Location location) {
        for (MatchInstance instance : instances.values()) {
            final boolean[] protectedRegion = {false};
            instance.run(() -> {
                if (!instance.config().protectArena) return;
                protectedRegion[0] = (instance.game().isRunning()
                        && instance.arena().isInsideArenaColumns(location))
                        || instance.lobby().isInLobby(location);
            });
            if (protectedRegion[0]) return true;
        }
        return false;
    }

    public String statusSummary() {
        List<String> rows = new ArrayList<>();
        for (MatchInstance instance : instances.values()) {
            instance.run(() -> rows.add("#" + instance.id() + " " + instance.game().state()
                    + " " + instance.members().size() + "/" + instance.config().maxPlayers));
        }
        return String.join(", ", rows);
    }
}
