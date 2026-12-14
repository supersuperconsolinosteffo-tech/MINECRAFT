package dev.maceroulette.core;

/** Dispatches the network's existing hub command without choosing a destination locally. */
public final class NetworkHubCommand {
    public static final String COMMAND = "hub";

    @FunctionalInterface
    public interface Dispatcher {
        boolean dispatchAsPlayer(String command);
    }

    private NetworkHubCommand() { }

    /** Returns false when there is no command executor or the executor rejects the command. */
    public static boolean dispatch(Dispatcher dispatcher) {
        return dispatcher != null && dispatcher.dispatchAsPlayer(COMMAND);
    }
}
