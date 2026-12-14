package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ArenaSlot;
import dev.maceroulette.core.ArenaRegionPolicy;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.MatchAllocationPolicy;
import dev.maceroulette.core.SpectatorBoundaryPolicy;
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
    private ArenaSlotStore slotStore;

    public MatchRegistry(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    public void initialize() {
        recoverStaleInstanceJournals();
        slotStore = new ArenaSlotStore(plugin);
        slotStore.migrateLegacyPrimary();
        ConfigModel base = plugin.configManager().load();
        for (ArenaSlot slot : slotStore.all()) {
            if (slot.id() == 1 || slot.centerConfigured() || slot.lobbyConfigured()) create(slot, base);
        }
    }

    /** Restore any regions left by dynamically allocated instances during a prior process lifetime. */
    private void recoverStaleInstanceJournals() {
        File folder = plugin.getDataFolder();
        File[] files = folder.listFiles();
        if (files == null) return;
        java.util.regex.Pattern pattern = java.util.regex.Pattern.compile(
                "(?:(?:arena|lobby)-journal|(?:waiting|spectator)-barrier-journal)-match-(\\d+)\\.yml");
        for (File file : files) {
            java.util.regex.Matcher matcher = pattern.matcher(file.getName());
            if (!matcher.matches()) continue;
            int id;
            try { id = Integer.parseInt(matcher.group(1)); }
            catch (NumberFormatException ignored) { continue; }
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
    }

    private MatchInstance create(ArenaSlot slot, ConfigModel base) {
        MatchInstance existing = instances.get(slot.id());
        if (existing != null) {
            existing.run(() -> existing.reconfigure(base, slot));
            return existing;
        }
        MatchInstance match = new MatchInstance(plugin, slot, base);
        instances.put(slot.id(), match);
        plugin.getLogger().info("[arenas] Prepared slot #" + slot.id() + " (configured=" + slot.configured()
                + ", generated=" + slot.generated() + ")");
        return match;
    }

    public MatchInstance primary() {
        return instances.values().stream().findFirst().orElse(null);
    }

    public List<MatchInstance> instances() {
        return List.copyOf(instances.values());
    }

    /** Only manually configured and successfully generated slots are exposed to matchmaking UI. */
    public List<MatchInstance> selectableInstances() {
        return instances.values().stream().filter(MatchInstance::ready).toList();
    }

    public ArenaSlot slot(int id) {
        if (!ArenaSlot.validId(id)) return null;
        return slotStore.get(id);
    }

    public List<ArenaSlot> slots() {
        return slotStore.all();
    }

    public MatchInstance saveSlot(ArenaSlot slot) {
        slotStore.save(slot);
        MatchInstance instance = create(slot, plugin.configManager().model());
        if (slot.generated()) instance.finishReset();
        return instance;
    }

    public boolean markGenerated(int id) {
        ArenaSlot slot = slot(id);
        if (slot == null || !slot.configured()) return false;
        ArenaSlot ready = slot.withGenerated(true);
        slotStore.save(ready);
        create(ready, plugin.configManager().model());
        return true;
    }

    public java.util.Optional<ArenaRegionPolicy.Conflict> overlapConflict(ArenaSlot candidate) {
        return ArenaRegionPolicy.conflict(candidate, slotStore.all(),
                plugin.configManager().model().startingRadius, 11.0);
    }

    /** Compatibility view for selector/admin code that only needs the conflicting ID. */
    public java.util.OptionalInt overlappingSlot(ArenaSlot candidate) {
        var conflict = overlapConflict(candidate);
        return conflict.isEmpty() ? java.util.OptionalInt.empty()
                : java.util.OptionalInt.of(conflict.get().slotId());
    }

    public java.util.Optional<SpectatorBoundaryPolicy.Conflict> spectatorBoundaryConflict(int id) {
        ArenaSlot candidate = slot(id);
        if (candidate == null) return java.util.Optional.empty();
        ConfigModel cfg = plugin.configManager().model();
        return SpectatorBoundaryPolicy.conflict(candidate, slotStore.all(), cfg.startingRadius, 11.0,
                cfg.floorThickness, cfg.clearAboveHeight);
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

    /** Removes queue membership only; a stale or forged queue item cannot forfeit a live match. */
    public synchronized boolean leaveQueued(Player player) {
        return leaveQueued(player, false);
    }

    /** Removes queue membership without routing to the internal Mace Roulette lobby. */
    public synchronized boolean leaveQueuedForExternalReturn(Player player) {
        return leaveQueued(player, true);
    }

    private boolean leaveQueued(Player player, boolean externalReturn) {
        MatchInstance instance = membership.get(player.getUniqueId());
        if (instance == null || !instance.game().isQueued(player)
                || instance.game().isParticipant(player)) return false;
        final boolean[] removed = {false};
        instance.run(() -> removed[0] = externalReturn
                ? instance.game().leaveQueuedForExternalReturn(player)
                : instance.game().leaveQueued(player));
        if (removed[0]) membership.remove(player.getUniqueId(), instance);
        return removed[0];
    }

    /** Called on the Paper main thread; synchronized as an invariant against future async callers. */
    public synchronized MatchInstance join(Player player, int excludedInstanceId) {
        return allocate(player, excludedInstanceId);
    }

    private MatchInstance allocate(Player player, int excludedInstanceId) {
        UUID uuid = player.getUniqueId();
        MatchInstance already = membership.get(uuid);
        if (already != null) {
            already.run(() -> already.game().join(player));
            return already;
        }
        java.util.List<MatchAllocationPolicy.Candidate> candidates = instances.values().stream()
                .filter(MatchInstance::ready)
                .map(instance -> MatchAllocationPolicy.snapshot(instance.id(), instance.game().state(),
                        instance.game().queue().size(), instance.config().maxPlayers,
                        instance.game().session() != null, instance.resetBarrierComplete()))
                .toList();
        int selectedId = MatchAllocationPolicy.choose(candidates, excludedInstanceId).orElse(-1);
        MatchInstance chosen = instances.get(selectedId);
        if (chosen == null) return null; // all eligible manual slots are full or unavailable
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
        if (target == null || !target.ready()) return null;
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
        UUID uuid = player.getUniqueId();
        MatchInstance source = membership.get(uuid);
        int excluded = source != null ? source.id() : lastCompletedInstance.getOrDefault(uuid, -1);
        MatchInstance target = chooseInstance(excluded);
        if (target == null) return null; // never requeue into the match just left or create an instance

        if (source != null) {
            if (!source.game().isEliminated(player)) return null;
            if (!source.playerStates().transferTo(target.playerStates(), uuid)) return null;
            final boolean[] detached = {false};
            source.run(() -> detached[0] = source.game().detachEliminatedSpectator(uuid));
            if (!detached[0]) {
                target.playerStates().transferTo(source.playerStates(), uuid);
                return null;
            }
            source.items().removeSpectatorItems(player);
            membership.remove(uuid, source);
        }

        target.run(() -> target.game().join(player));
        if (target.game().isQueued(player) || target.game().isParticipant(player)) {
            membership.put(uuid, target);
            lastCompletedInstance.remove(uuid);
            return target;
        }
        // Eligibility was checked synchronously above; this only protects against an unexpected
        // plugin callback refusing admission. Restore the pre-match snapshot ownership if possible.
        if (source != null) {
            target.playerStates().transferTo(source.playerStates(), uuid);
            source.run(() -> source.game().rejoinDetachedEliminated(uuid));
            membership.put(uuid, source);
            source.items().giveSpectatorItems(player);
        }
        return null;
    }

    private MatchInstance chooseInstance(int excludedId) {
        List<MatchAllocationPolicy.Candidate> candidates = instances.values().stream()
                .filter(MatchInstance::ready)
                .map(instance -> MatchAllocationPolicy.snapshot(instance.id(), instance.game().state(),
                        instance.game().queue().size(), instance.config().maxPlayers,
                        instance.game().session() != null, instance.resetBarrierComplete()))
                .toList();
        return instances.get(MatchAllocationPolicy.choose(candidates, excludedId).orElse(-1));
    }

    /**
     * Restores and detaches an eliminated spectator before an external server command is dispatched.
     * Unlike returnEliminatedToHub, this never teleports or gives internal-lobby items.
     */
    public synchronized boolean detachEliminatedForExternalReturn(Player player) {
        MatchInstance source = membership.get(player.getUniqueId());
        if (source == null || !source.game().isEliminated(player)) return false;
        final boolean[] detached = {false};
        source.run(() -> {
            boolean restored = source.playerStates().restore(player, false);
            if (!restored) {
                player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                player.setAllowFlight(false);
                player.setFlying(false);
                player.setFallDistance(0.0f);
            }
            source.items().removeSpectatorItems(player);
            detached[0] = source.game().detachEliminatedSpectator(player.getUniqueId());
            if (detached[0]) source.items().purge(player);
        });
        if (!detached[0]) return false;
        membership.remove(player.getUniqueId(), source);
        return true;
    }

    /** Returns an eliminated player to the exact configured hub and detaches them from the source runtime. */
    public synchronized boolean returnEliminatedToHub(Player player) {
        MatchInstance source = membership.get(player.getUniqueId());
        if (source == null || !source.game().isEliminated(player) || plugin.hubLocation() == null) return false;
        if (!plugin.teleportToConfiguredHub(player)) return false;
        final boolean[] detached = {false};
        source.run(() -> {
            boolean restored = source.playerStates().restore(player, false);
            if (!restored) {
                player.setGameMode(org.bukkit.GameMode.SURVIVAL);
                player.setAllowFlight(false);
                player.setFlying(false);
                player.setFallDistance(0.0f);
            }
            source.items().removeSpectatorItems(player);
            detached[0] = source.game().detachEliminatedSpectator(player.getUniqueId());
        });
        if (!detached[0]) return false;
        membership.remove(player.getUniqueId(), source);
        MatchInstance home = primary();
        if (home != null) home.run(() -> home.lobby().giveLobbyItems(player));
        return true;
    }

    public synchronized void clearMembership(MatchInstance instance) {
        membership.entrySet().removeIf(entry -> entry.getValue() == instance);
    }

    public void handleJoin(Player player) {
        handleJoin(player, false);
    }

    public void handleJoin(Player player, boolean authoritativeHubArrival) {
        MatchInstance instance = forPlayer(player);
        if (instance != null) {
            instance.run(() -> instance.game().handleJoin(player, authoritativeHubArrival));
            return;
        }
        for (MatchInstance candidate : instances.values()) {
            if (candidate.playerStates().has(player.getUniqueId())) {
                candidate.run(() -> candidate.game().handleJoin(player, authoritativeHubArrival));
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
                    home.game().handleJoin(player, authoritativeHubArrival);
                });
            } else {
                home.run(() -> home.game().handleJoin(player, authoritativeHubArrival));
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
        MatchInstance home = primary();
        if (home != null) {
            home.run(() -> {
                for (Player player : plugin.getServer().getOnlinePlayers()) {
                    if (!isParticipant(player)) home.lobby().giveLobbyItems(player);
                }
            });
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
            if (!instance.slot().centerConfigured()) continue;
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
            if (!instance.slot().centerConfigured() && !instance.slot().lobbyConfigured()) continue;
            final boolean[] protectedRegion = {false};
            instance.run(() -> {
                if (!instance.config().protectArena) return;
                protectedRegion[0] = (instance.slot().centerConfigured() && instance.game().isRunning()
                        && instance.arena().isInsideArenaColumns(location))
                        || (instance.slot().lobbyConfigured() && instance.lobby().isInLobby(location));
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
