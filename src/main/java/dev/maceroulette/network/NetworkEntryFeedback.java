package dev.maceroulette.network;

import dev.maceroulette.network.control.NetworkMessage;

/** Player-safe feedback for the existing frontend-to-proxy/backend admission protocol. */
public final class NetworkEntryFeedback {
    private NetworkEntryFeedback() { }

    public static String forResponse(NetworkMessage response) {
        if (response == null) return rejected();
        if (response.type() == NetworkMessage.Type.ADMISSION_RESULT) {
            return switch (response.status()) {
                case "TRANSFER_PENDING", "TRANSFER_STARTED" -> "Connecting to your Mace Roulette match...";
                case "ADMITTED" -> "You are already admitted to a Mace Roulette match.";
                default -> rejected();
            };
        }
        if (response.type() != NetworkMessage.Type.ERROR) return rejected();
        return switch (response.status()) {
            case "PLAYER_ALREADY_ATTACHED", "ALREADY_MEMBER" ->
                    "You are already in a Mace Roulette match.";
            case "PLAYER_ALREADY_RESERVED", "PLAYER_TRANSFER_IN_PROGRESS" ->
                    "Your Mace Roulette request is already in progress.";
            case "NO_ELIGIBLE_MATCH", "NO_MATCH_AVAILABLE", "INSTANCE_LIMIT_REACHED", "CREATION_EXHAUSTED", "FULL" ->
                    "No Mace Roulette match is available right now. Please try again later.";
            case "BACKEND_UNAVAILABLE", "BACKEND_SERVER_UNREGISTERED", "PROXY_CLOSED" ->
                    "The Mace Roulette network is temporarily unavailable. Please try again shortly.";
            case "PLAYER_NOT_ON_FRONTEND" ->
                    "Join Mace Roulette from the configured Hub or Minigames server.";
            case "PLAYER_NOT_CONNECTED" ->
                    "Your connection changed before the request completed. Please try again.";
            case "MATCH_PROVISION_FAILED" ->
                    "A match could not be prepared safely. Please try again later.";
            default -> rejected();
        };
    }

    public static String proxyUnavailable() {
        return "Could not reach the game network. Please try again shortly.";
    }

    public static String requestInProgress() {
        return "Your Mace Roulette request is already in progress.";
    }

    public static String permissionDenied() {
        return "You do not have permission to join Mace Roulette.";
    }

    private static String rejected() {
        return "Mace Roulette could not accept that request. Please try again shortly.";
    }
}
