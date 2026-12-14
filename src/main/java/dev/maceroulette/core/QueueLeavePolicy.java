package dev.maceroulette.core;

import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

/** Pure rules for the queue-only leave control; queue membership itself remains owned by GameManager. */
public final class QueueLeavePolicy {
    public static final int CENTER_HOTBAR_SLOT = 4;

    public enum Click { LEFT_AIR, LEFT_BLOCK, RIGHT_AIR, RIGHT_BLOCK, OTHER }
    public enum Placement { CENTER_SLOT, STORAGE_SLOT, OFF_HAND, UNAVAILABLE }

    private QueueLeavePolicy() { }

    public static boolean handles(Click click) {
        return click != null && click != Click.OTHER;
    }

    /** Recognizes both the canonical offhand click and APIs exposing it as a hotbar swap. */
    public static boolean isOffhandSwap(ClickType click, InventoryAction action, int hotbarButton) {
        return click == ClickType.SWAP_OFFHAND
                || action == InventoryAction.HOTBAR_SWAP && hotbarButton == 40;
    }

    /** Cancel only when the tagged item is directly involved or is the offhand swap source. */
    public static boolean blocksInventoryClick(boolean taggedClickedCursorOrHotbar,
                                               boolean taggedOffhand, boolean offhandSwap) {
        return taggedClickedCursorOrHotbar || taggedOffhand && offhandSwap;
    }

    /** Active participants must never be detached by a queue control, even if a stale copy exists. */
    public static boolean mayLeaveQueue(boolean queued, boolean activeParticipant) {
        return queued && !activeParticipant;
    }

    public static Placement placement(boolean centerAvailable, boolean storageAvailable,
                                      boolean offHandAvailable) {
        if (centerAvailable) return Placement.CENTER_SLOT;
        if (storageAvailable) return Placement.STORAGE_SLOT;
        if (offHandAvailable) return Placement.OFF_HAND;
        return Placement.UNAVAILABLE;
    }

    /** Exact PDC kind check; material and display name are deliberately irrelevant. */
    public static boolean isTaggedKind(String kind) {
        return "queue_leave".equals(kind);
    }

    /** Returns every matching index so cleanup can clear all tagged copies without touching others. */
    public static <T> List<Integer> taggedIndices(List<T> items, Predicate<T> isTagged) {
        List<Integer> result = new ArrayList<>();
        if (items == null || isTagged == null) return result;
        for (int index = 0; index < items.size(); index++) {
            if (isTagged.test(items.get(index))) result.add(index);
        }
        return result;
    }
}
