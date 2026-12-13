package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.Messages;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

/**
 * Creates the only items the game ever hands out. Every item carries a persistent data tag so
 * the plugin can find, count and delete its own items without ever touching player property.
 */
public final class ItemFactory {

    public static final String KIND_MACE = "mace";
    public static final String KIND_WIND_CHARGE = "wind_charge";
    public static final String KIND_SWAP = "swap";
    public static final String KIND_COMPASS = "join_compass";

    /**
     * Hotbar slot the swap item is handed out in. Slots 0 and 1 belong to the mace and the wind
     * charge, so the swap sits at the far end of the bar where it cannot be hit by accident.
     */
    public static final int SWAP_SLOT = 8;

    private final MaceRoulettePlugin plugin;
    private final NamespacedKey gameItemKey;
    private final NamespacedKey kindKey;
    private final NamespacedKey instanceKey;
    private final int instanceId;

    public ItemFactory(MaceRoulettePlugin plugin) {
        this(plugin, 1);
    }

    public ItemFactory(MaceRoulettePlugin plugin, int instanceId) {
        this.plugin = plugin;
        this.instanceId = instanceId;
        this.gameItemKey = new NamespacedKey(plugin, "game_item");
        this.kindKey = new NamespacedKey(plugin, "game_kind");
        this.instanceKey = new NamespacedKey(plugin, "match_instance");
    }

    public ItemStack mace() {
        ItemStack stack = new ItemStack(Material.MACE);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            Messages messages = plugin.messages();
            meta.displayName(dev.maceroulette.util.Text.of(messages.raw("item.mace.name")));
            meta.lore(messages.lines("item.mace.lore"));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_UNBREAKABLE, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            meta.setUnbreakable(plugin.config().unbreakableMace);
            meta.setEnchantmentGlintOverride(Boolean.TRUE);
            tag(meta, KIND_MACE);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    public ItemStack windCharge() {
        ItemStack stack = new ItemStack(Material.WIND_CHARGE);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            Messages messages = plugin.messages();
            meta.displayName(dev.maceroulette.util.Text.of(messages.raw("item.wind.name")));
            meta.lore(messages.lines("item.wind.lore"));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            tag(meta, KIND_WIND_CHARGE);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /**
     * The one-use swap item: right-clicking it runs exactly the same logic as {@code /swap}.
     *
     * <p>The material is configurable ({@code swap.item-material}, default {@code ECHO_SHARD}) but
     * the tagged item - not the material - is what the plugin recognises, so an ordinary item of the
     * same type is never affected.</p>
     */
    public ItemStack swapItem() {
        Material material = swapMaterial();
        ItemStack stack = new ItemStack(material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            Messages messages = plugin.messages();
            meta.displayName(dev.maceroulette.util.Text.of(messages.raw("item.swap.name")));
            meta.lore(messages.lines("item.swap.lore"));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES, ItemFlag.HIDE_ADDITIONAL_TOOLTIP);
            meta.setEnchantmentGlintOverride(Boolean.TRUE);
            tag(meta, KIND_SWAP);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    /** Resolves {@code swap.item-material}, falling back to the default when it is not an item. */
    private Material swapMaterial() {
        String configured = plugin.config().swapItemMaterial;
        Material fallback = Material.matchMaterial(
                dev.maceroulette.core.ConfigModel.DEFAULT_SWAP_ITEM_MATERIAL);
        try {
            Material material = configured == null ? null : Material.matchMaterial(configured);
            if (material == null || material.isAir() || !material.isItem()) {
                plugin.getLogger().warning("[items] swap.item-material '" + configured
                        + "' is not a usable item; using "
                        + dev.maceroulette.core.ConfigModel.DEFAULT_SWAP_ITEM_MATERIAL + ".");
                return fallback;
            }
            return material;
        } catch (RuntimeException e) {
            // An API build without isItem() (or an exotic material) must never break a match.
            plugin.getLogger().warning("[items] swap.item-material '" + configured
                    + "' could not be resolved (" + e.getClass().getSimpleName() + "); using "
                    + dev.maceroulette.core.ConfigModel.DEFAULT_SWAP_ITEM_MATERIAL + ".");
            return fallback;
        }
    }

    public ItemStack joinCompass() {
        Material material = Material.matchMaterial(plugin.config().lobbyJoinItemMaterial);
        ItemStack stack = new ItemStack(material == null ? Material.COMPASS : material);
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            Messages messages = plugin.messages();
            meta.displayName(dev.maceroulette.util.Text.of(messages.raw("item.compass.name")));
            meta.lore(messages.lines("item.compass.lore"));
            meta.addItemFlags(ItemFlag.HIDE_ATTRIBUTES);
            tag(meta, KIND_COMPASS);
            stack.setItemMeta(meta);
        }
        return stack;
    }

    private void tag(ItemMeta meta, String kind) {
        PersistentDataContainer container = meta.getPersistentDataContainer();
        container.set(gameItemKey, PersistentDataType.BYTE, (byte) 1);
        container.set(kindKey, PersistentDataType.STRING, kind);
        // Lobby compasses are portable across match regions; all round items are instance-bound.
        container.set(instanceKey, PersistentDataType.INTEGER,
                KIND_COMPASS.equals(kind) ? 0 : instanceId);
    }

    public boolean isGameItem(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return false;
        }
        PersistentDataContainer container = meta.getPersistentDataContainer();
        if (!container.has(gameItemKey, PersistentDataType.BYTE)) return false;
        String kind = container.get(kindKey, PersistentDataType.STRING);
        if (KIND_COMPASS.equals(kind)) return false;
        Integer owner = container.get(instanceKey, PersistentDataType.INTEGER);
        return owner != null && owner == instanceId;
    }

    public String kindOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        PersistentDataContainer container = meta.getPersistentDataContainer();
        String kind = container.get(kindKey, PersistentDataType.STRING);
        Integer owner = container.get(instanceKey, PersistentDataType.INTEGER);
        if (KIND_COMPASS.equals(kind) && Integer.valueOf(0).equals(owner)) return kind;
        return owner != null && owner == instanceId ? kind : null;
    }

    public boolean isMace(ItemStack stack) {
        return stack != null && stack.getType() == Material.MACE;
    }

    public boolean isGameMace(ItemStack stack) {
        return KIND_MACE.equals(kindOf(stack));
    }

    public boolean isGameWindCharge(ItemStack stack) {
        return KIND_WIND_CHARGE.equals(kindOf(stack));
    }

    public boolean isJoinCompass(ItemStack stack) {
        return KIND_COMPASS.equals(kindOf(stack));
    }

    public boolean isGameSwap(ItemStack stack) {
        return KIND_SWAP.equals(kindOf(stack));
    }

    /** Number of swap items the player carries (any slot, including off hand). */
    public int countSwap(Player player) {
        int found = 0;
        for (ItemStack stack : player.getInventory().getContents()) {
            if (isGameSwap(stack)) {
                found += stack.getAmount();
            }
        }
        if (isGameSwap(player.getInventory().getItemInOffHand())) {
            found += player.getInventory().getItemInOffHand().getAmount();
        }
        return found;
    }

    /**
     * Makes sure a living player carries exactly one swap item.
     *
     * <p>Idempotent on purpose: it is called when the match starts, at the start of every round and
     * after the assassin's items are delivered (that path purges the inventory first). Extra copies
     * - which a bug could only create by bypassing the drop/pickup guards - are deleted here, and the
     * item is never placed if the inventory has no room, so it can never be spawned into the world.</p>
     */
    public void ensureSwapItem(Player player) {
        int carried = countSwap(player);
        if (carried > 1) {
            removeSwapItem(player);
            carried = 0;
        }
        if (carried == 1) {
            return;
        }
        ItemStack item = swapItem();
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        if (inventory.getItem(SWAP_SLOT) == null || inventory.getItem(SWAP_SLOT).getType().isAir()) {
            inventory.setItem(SWAP_SLOT, item);
        } else {
            int free = inventory.firstEmpty();
            if (free < 0) {
                return; // no room: better no item than an item on the floor
            }
            inventory.setItem(free, item);
        }
        player.updateInventory();
    }

    /** Removes every swap item from a player and returns how many were removed. */
    public int removeSwapItem(Player player) {
        int removed = 0;
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        boolean changed = false;
        for (int i = 0; i < contents.length; i++) {
            if (isGameSwap(contents[i])) {
                removed += contents[i].getAmount();
                inventory.setItem(i, null);
                changed = true;
            }
        }
        if (isGameSwap(inventory.getItemInOffHand())) {
            removed += inventory.getItemInOffHand().getAmount();
            inventory.setItemInOffHand(null);
            changed = true;
        }
        if (isGameSwap(player.getItemOnCursor())) {
            removed += player.getItemOnCursor().getAmount();
            player.setItemOnCursor(null);
            changed = true;
        }
        if (changed) {
            player.updateInventory();
        }
        return removed;
    }

    /** Counts the game items of a kind in an inventory (used by the duplication guard). */
    public int countIn(org.bukkit.inventory.Inventory inventory, String kind) {
        int found = 0;
        if (inventory == null) {
            return 0;
        }
        for (ItemStack stack : inventory.getContents()) {
            if (stack != null && kind.equals(kindOf(stack))) {
                found += stack.getAmount();
            }
        }
        return found;
    }

    /** Removes every game item from a player (inventory, armour, off hand, cursor). */
    public int purge(org.bukkit.entity.Player player) {
        int removed = 0;
        org.bukkit.inventory.PlayerInventory inventory = player.getInventory();
        ItemStack[] contents = inventory.getContents();
        for (int i = 0; i < contents.length; i++) {
            if (isGameItem(contents[i])) {
                removed += contents[i].getAmount();
                inventory.setItem(i, null);
            }
        }
        ItemStack[] armor = inventory.getArmorContents();
        for (int i = 0; i < armor.length; i++) {
            if (isGameItem(armor[i])) {
                removed += armor[i].getAmount();
                armor[i] = null;
            }
        }
        inventory.setArmorContents(armor);
        if (isGameItem(inventory.getItemInOffHand())) {
            removed += inventory.getItemInOffHand().getAmount();
            inventory.setItemInOffHand(null);
        }
        if (isGameItem(player.getItemOnCursor())) {
            removed += player.getItemOnCursor().getAmount();
            player.setItemOnCursor(null);
        }
        if (removed > 0) {
            player.updateInventory();
        }
        return removed;
    }

    public int purgeAll() {
        int removed = 0;
        for (org.bukkit.entity.Player player : plugin.getServer().getOnlinePlayers()) {
            removed += purge(player);
        }
        return removed;
    }

    public List<String> allKinds() {
        return List.of(KIND_MACE, KIND_WIND_CHARGE, KIND_SWAP, KIND_COMPASS);
    }
}
