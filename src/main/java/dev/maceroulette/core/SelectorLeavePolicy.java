package dev.maceroulette.core;

/** Revalidated action for the selector's queue-leave button. It intentionally never forfeits. */
public final class SelectorLeavePolicy {
    public enum Action { LEAVE_QUEUE, ACTIVE_MATCH_NOTICE, NOT_QUEUED }

    private SelectorLeavePolicy() { }

    public static Action decide(boolean currentlyQueued, boolean activeParticipant) {
        if (currentlyQueued) return Action.LEAVE_QUEUE;
        if (activeParticipant) return Action.ACTIVE_MATCH_NOTICE;
        return Action.NOT_QUEUED;
    }
}
