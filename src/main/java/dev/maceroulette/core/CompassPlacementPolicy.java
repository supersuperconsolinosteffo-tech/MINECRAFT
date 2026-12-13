package dev.maceroulette.core;

/** Pure no-overwrite placement decision for protecting the selector item in inventory index zero. */
public final class CompassPlacementPolicy {
    public record Displacement(int inventorySlot, boolean useOffhand, boolean possible) { }

    private CompassPlacementPolicy() { }

    /**
     * Finds the first empty/non-compass inventory slot, then the offhand if empty. Input indices
     * follow Bukkit's PlayerInventory layout; index zero is never considered.
     */
    public static Displacement choose(boolean[] occupied, boolean offhandOccupied) {
        if (occupied == null || occupied.length <= ConfigModel.JOIN_COMPASS_INVENTORY_SLOT) {
            return new Displacement(-1, false, false);
        }
        for (int slot = 1; slot < Math.min(36, occupied.length); slot++) {
            if (!occupied[slot]) return new Displacement(slot, false, true);
        }
        return offhandOccupied ? new Displacement(-1, false, false)
                : new Displacement(-1, true, true);
    }
}
