package dev.maceroulette.core;

/** Runs the server's /hub command through the same preprocess-then-dispatch path as a player command. */
public final class NetworkHubCommand {
    public static final String COMMAND = "hub";
    public static final String PLAYER_COMMAND = "/" + COMMAND;

    @FunctionalInterface
    public interface Preprocessor {
        PreprocessResult preprocessAsPlayer(String command);
    }

    @FunctionalInterface
    public interface Dispatcher {
        boolean dispatchAsPlayer(String command);
    }

    /** Snapshot of Bukkit's PlayerCommandPreprocessEvent after all server plugins have observed it. */
    public record PreprocessResult(boolean cancelled, String message) { }

    private NetworkHubCommand() { }

    /**
     * Mirrors the normal player command pipeline. A cancelled preprocess event means a server
     * plugin (for example, a proxy bridge) consumed the command; otherwise dispatch the possibly
     * rewritten command through Bukkit's command map as the same player.
     */
    public static boolean dispatch(Preprocessor preprocessor, Dispatcher dispatcher) {
        if (preprocessor == null) return false;
        PreprocessResult result = preprocessor.preprocessAsPlayer(PLAYER_COMMAND);
        if (result == null) return false;
        if (result.cancelled()) return true;
        String message = result.message();
        if (dispatcher == null || message == null || !message.startsWith("/") || message.length() < 2) {
            return false;
        }
        return dispatcher.dispatchAsPlayer(message.substring(1));
    }
}
