package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.config.Messages;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemFlag;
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
    public static final String KIND_COMPASS = "join_compass";

    private final MaceRoulettePlugin plugin;
    private final NamespacedKey gameItemKey;
    private final NamespacedKey kindKey;

    public ItemFactory(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.gameItemKey = new NamespacedKey(plugin, "game_item");
        this.kindKey = new NamespacedKey(plugin, "game_kind");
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

    public ItemStack joinCompass() {
        ItemStack stack = new ItemStack(Material.COMPASS);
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
    }

    public boolean isGameItem(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return false;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return false;
        }
        return meta.getPersistentDataContainer().has(gameItemKey, PersistentDataType.BYTE);
    }

    public String kindOf(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) {
            return null;
        }
        ItemMeta meta = stack.getItemMeta();
        if (meta == null) {
            return null;
        }
        return meta.getPersistentDataContainer().get(kindKey, PersistentDataType.STRING);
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
        return List.of(KIND_MACE, KIND_WIND_CHARGE, KIND_COMPASS);
    }
}
