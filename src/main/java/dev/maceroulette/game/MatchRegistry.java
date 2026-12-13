package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.core.GameState;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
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
        create(plugin.configManager().model(), 0.0, 0.0);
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
        UUID uuid = player.getUniqueId();
        MatchInstance already = membership.get(uuid);
        if (already != null) {
            already.run(() -> already.game().join(player));
            return already;
        }
        MatchInstance chosen = instances.values().stream()
                .filter(instance -> instance.id() != excludedInstanceId)
                .filter(MatchInstance::acceptsPlayers)
                .min(Comparator.comparingInt(MatchInstance::id))
                .orElse(null);
        if (chosen == null) {
            // A cleanup barrier is a hard allocation stop: wait for it to finish instead of
            // replacing a runtime whose arena/player restoration is still in flight.
            if (instances.values().stream().anyMatch(MatchInstance::resetting)) return null;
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
        MatchInstance chosen = join(player, excluded);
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
            home.run(() -> home.game().handleJoin(player));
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
            instance.shutdown();
        }
        membership.clear();
    }

    public boolean anyMatchRunning() {
        for (MatchInstance instance : instances.values()) {
            if (instance.game().isRunning()) return true;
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
