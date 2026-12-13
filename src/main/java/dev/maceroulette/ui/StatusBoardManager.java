package dev.maceroulette.ui;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.game.MatchInstance;
import dev.maceroulette.game.MatchRegistry;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

/** Per-viewer lobby/status sidebar; restores the viewer's previous board on quit/disable. */
@SuppressWarnings("deprecation")
public final class StatusBoardManager {
    private static final String[] ENTRIES = {"§0", "§1", "§2", "§3", "§4"};
    private static final String[] TEAMS = {"mrline0", "mrline1", "mrline2", "mrline3", "mrline4"};
    private final MaceRoulettePlugin plugin;
    private final Map<UUID, BoardState> boards = new HashMap<>();
    private final Set<UUID> yieldedToOtherPlugin = new HashSet<>();

    private record BoardState(Scoreboard board, Scoreboard previous, Team[] lines) { }

    public StatusBoardManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    public void tick() {
        MatchRegistry registry = plugin.matches();
        if (registry == null) return;
        Set<UUID> online = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            online.add(player.getUniqueId());
            update(player, registry);
        }
        for (UUID uuid : Set.copyOf(boards.keySet())) {
            if (!online.contains(uuid)) boards.remove(uuid);
        }
    }

    private void update(Player player, MatchRegistry registry) {
        UUID uuid = player.getUniqueId();
        if (yieldedToOtherPlugin.contains(uuid)) return;
        BoardState state = boards.get(uuid);
        if (state != null && player.getScoreboard() != state.board()) {
            // Another plugin deliberately replaced the sidebar; do not fight it every tick.
            boards.remove(uuid);
            yieldedToOtherPlugin.add(uuid);
            return;
        }
        if (state == null) {
            Scoreboard previous = player.getScoreboard();
            Scoreboard board = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective objective = board.registerNewObjective("mrstatus", "dummy", "§b§lMACE ROULETTE");
            objective.setDisplaySlot(DisplaySlot.SIDEBAR);
            Team[] lines = new Team[ENTRIES.length];
            for (int i = 0; i < ENTRIES.length; i++) {
                Team team = board.registerNewTeam(TEAMS[i]);
                team.addEntry(ENTRIES[i]);
                objective.getScore(ENTRIES[i]).setScore(ENTRIES.length - i);
                lines[i] = team;
            }
            state = new BoardState(board, previous, lines);
            boards.put(uuid, state);
            player.setScoreboard(board);
        }
        MatchInstance instance = registry.forPlayer(player);
        if (instance == null) instance = registry.primary();
        int current = instance == null ? 0 : instance.members().size();
        int capacity = instance == null ? 8 : instance.config().maxPlayers;
        String status = instance == null ? "WAITING" : switch (instance.game().state()) {
            case WAITING -> "WAITING";
            case COUNTDOWN -> "COUNTDOWN";
            case RESETTING, COMPLETE -> "RESET";
            default -> "LIVE";
        };
        String[] text = {
                "§7/mr menu",
                "§fMatches: §b" + registry.instances().size(),
                "§fPlayers: §b" + current + "§7/§b" + capacity,
                "§b" + status,
                "§7Match #" + (instance == null ? 1 : instance.id())
        };
        for (int i = 0; i < text.length; i++) state.lines()[i].setPrefix(text[i]);
    }

    public void forget(Player player) {
        UUID uuid = player.getUniqueId();
        BoardState state = boards.remove(uuid);
        yieldedToOtherPlugin.remove(uuid);
        if (state != null && player.getScoreboard() == state.board()) {
            player.setScoreboard(state.previous());
        }
    }

    public void restoreAll() {
        for (Player player : Bukkit.getOnlinePlayers()) forget(player);
        boards.clear();
        yieldedToOtherPlugin.clear();
    }
}
