package dev.maceroulette.core;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Explicit, validated game state machine.
 *
 * <p>Illegal transitions are rejected (and reported) instead of silently corrupting the match.
 * This is the single authority for "what phase are we in" and prevents duplicate callbacks
 * (for example two damage events trying to end the same round).</p>
 */
public final class StateMachine {

    private static final Map<GameState, Set<GameState>> ALLOWED = build();

    private final Consumer<String> rejectionSink;
    private final List<GameState> history = new ArrayList<>();
    private GameState current = GameState.WAITING;

    public StateMachine() {
        this(ignored -> { });
    }

    public StateMachine(Consumer<String> rejectionSink) {
        this.rejectionSink = rejectionSink == null ? ignored -> { } : rejectionSink;
        history.add(current);
    }

    private static Map<GameState, Set<GameState>> build() {
        Map<GameState, Set<GameState>> map = new EnumMap<>(GameState.class);
        map.put(GameState.WAITING, EnumSet.of(GameState.COUNTDOWN, GameState.STARTING, GameState.RESETTING));
        map.put(GameState.COUNTDOWN, EnumSet.of(GameState.STARTING, GameState.WAITING, GameState.RESETTING));
        map.put(GameState.STARTING, EnumSet.of(GameState.ROUND_INTRO, GameState.WAITING, GameState.RESETTING));
        map.put(GameState.ROUND_INTRO, EnumSet.of(GameState.ASSASSIN_ANNOUNCE,
                GameState.ROUND_RESOLVING, GameState.ENDING, GameState.RESETTING));
        map.put(GameState.ASSASSIN_ANNOUNCE, EnumSet.of(GameState.MACE_TRAVEL, GameState.ROUND_RESOLVING, GameState.RESETTING));
        map.put(GameState.MACE_TRAVEL, EnumSet.of(GameState.ATTACK, GameState.ROUND_RESOLVING, GameState.RESETTING));
        map.put(GameState.ATTACK, EnumSet.of(GameState.ROUND_RESOLVING, GameState.RESETTING));
        map.put(GameState.ROUND_RESOLVING, EnumSet.of(GameState.SHRINKING, GameState.ENDING, GameState.RESETTING));
        map.put(GameState.SHRINKING, EnumSet.of(GameState.ROUND_INTRO, GameState.ENDING, GameState.RESETTING));
        map.put(GameState.ENDING, EnumSet.of(GameState.RESETTING));
        map.put(GameState.RESETTING, EnumSet.of(GameState.COMPLETE));
        map.put(GameState.COMPLETE, EnumSet.of(GameState.WAITING));
        return map;
    }

    public GameState current() {
        return current;
    }

    public boolean is(GameState state) {
        return current == state;
    }

    public boolean isAny(GameState... states) {
        for (GameState state : states) {
            if (current == state) {
                return true;
            }
        }
        return false;
    }

    /** Attempts a transition. Returns true when accepted. */
    public boolean transitionTo(GameState next) {
        if (next == null) {
            rejectionSink.accept("null state transition ignored (from " + current + ")");
            return false;
        }
        if (next == current) {
            rejectionSink.accept("duplicate transition to " + next + " ignored");
            return false;
        }
        Set<GameState> allowed = ALLOWED.getOrDefault(current, EnumSet.noneOf(GameState.class));
        if (!allowed.contains(next)) {
            rejectionSink.accept("illegal transition " + current + " -> " + next + " rejected");
            return false;
        }
        history.add(next);
        current = next;
        return true;
    }

    /** Emergency reset, always allowed (plugin disable, /stop, fatal error). */
    public void forceReset() {
        if (current != GameState.RESETTING) {
            history.add(GameState.RESETTING);
            current = GameState.RESETTING;
        }
    }

    public void resetToWaiting() {
        history.add(GameState.WAITING);
        current = GameState.WAITING;
    }

    public List<GameState> history() {
        return List.copyOf(history);
    }
}
