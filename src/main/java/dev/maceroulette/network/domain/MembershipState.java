package dev.maceroulette.network.domain;

/** Player attachment state within one match. Reservations are represented separately. */
public enum MembershipState {
    ADMITTED(true, true),
    SPECTATOR(true, false),
    ELIMINATED(true, false),
    DEPARTED(false, false);

    private final boolean consumesCapacity;
    private final boolean countsTowardStarting;

    MembershipState(boolean consumesCapacity, boolean countsTowardStarting) {
        this.consumesCapacity = consumesCapacity;
        this.countsTowardStarting = countsTowardStarting;
    }

    public boolean consumesCapacity() {
        return consumesCapacity;
    }

    /** Only successfully admitted, non-eliminated participants count toward the four-player start. */
    public boolean countsTowardStarting() {
        return countsTowardStarting;
    }
}
