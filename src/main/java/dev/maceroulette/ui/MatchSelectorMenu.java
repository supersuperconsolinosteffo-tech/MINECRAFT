package dev.maceroulette.ui;

import dev.maceroulette.MaceRoulettePlugin;
import dev.maceroulette.core.GameState;
import dev.maceroulette.core.SelectorLeavePolicy;
import dev.maceroulette.game.MatchInstance;
import dev.maceroulette.util.Text;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

/** Safe, refresh-on-open selector; all clicks are server-validated against current match state. */
public final class MatchSelectorMenu implements Listener {
    private static final int SIZE = 54;
    private static final int PAGE_SIZE = 28;
    private static final List<Integer> MATCH_SLOTS = List.of(10, 11, 12, 13, 14, 15, 16,
            19, 20, 21, 22, 23, 24, 25, 28, 29, 30, 31, 32, 33, 34,
            37, 38, 39, 40, 41, 42, 43);
    private final MaceRoulettePlugin plugin;
    private final NamespacedKey matchKey;
    private final Map<UUID, Long> lastAction = new HashMap<>();
    private final Map<UUID, Integer> pages = new HashMap<>();

    private static final class Holder implements InventoryHolder {
        private Inventory inventory;
        @Override public Inventory getInventory() { return inventory; }
    }

    public MatchSelectorMenu(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
        this.matchKey = new NamespacedKey(plugin, "selector_match_id");
    }

    public void forget(UUID playerId) {
        lastAction.remove(playerId);
        pages.remove(playerId);
    }

    public void open(Player player) {
        open(player, pages.getOrDefault(player.getUniqueId(), 0));
    }

    private void open(Player player, int requestedPage) {
        Holder holder = new Holder();
        Inventory inventory = Bukkit.createInventory(holder, SIZE, Text.of("&b&lMACE ROULETTE &8| &7MATCHES"));
        holder.inventory = inventory;
        for (int slot = 0; slot < SIZE; slot++) {
            inventory.setItem(slot, pane(Material.GRAY_STAINED_GLASS_PANE, " "));
        }
        List<MatchInstance> matches = plugin.matches().selectableInstances();
        if (matches.isEmpty()) {
            inventory.setItem(22, pane(Material.BARRIER,
                    "&cNo configured arena is ready. Ask an operator to run /mr setup <id>."));
        }
        int pagesTotal = Math.max(1, (matches.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.max(0, Math.min(requestedPage, pagesTotal - 1));
        pages.put(player.getUniqueId(), page);
        int start = page * PAGE_SIZE;
        for (int index = start; index < Math.min(matches.size(), start + PAGE_SIZE); index++) {
            inventory.setItem(MATCH_SLOTS.get(index - start), matchItem(matches.get(index)));
        }
        inventory.setItem(4, tagged(Material.BARRIER, -2, "&c&lLEAVE QUEUE",
                List.of("&7Leave your current waiting queue.", "&cDoes not forfeit an active match.")));
        inventory.setItem(45, pane(page > 0 ? Material.ARROW : Material.GRAY_DYE, "&ePrevious page"));
        inventory.setItem(47, pane(Material.PAPER, "&7Page &f" + (page + 1) + "&7/&f" + pagesTotal));
        inventory.setItem(49, tagged(Material.NETHER_STAR, -1,
                "&a&lQUICK JOIN", List.of("&7Join the lowest-ID manually configured, ready slot with room.",
                        "&7No arena is generated automatically.")));
        inventory.setItem(51, pane(page + 1 < pagesTotal ? Material.ARROW : Material.GRAY_DYE, "&eNext page"));
        inventory.setItem(53, pane(Material.BARRIER, "&cClose"));
        player.openInventory(inventory);
        player.playSound(player.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.6f, 1.1f);
    }

    private ItemStack matchItem(MatchInstance instance) {
        GameState state = instance.game().state();
        int current = instance.members().size();
        int capacity = instance.config().maxPlayers;
        boolean available = instance.acceptsPlayers();
        Material icon = !instance.resetBarrierComplete() ? Material.RED_CONCRETE
                : available && state == GameState.COUNTDOWN ? Material.YELLOW_CONCRETE
                : available ? Material.LIME_CONCRETE
                : state == GameState.RESETTING ? Material.RED_CONCRETE
                : Material.ORANGE_CONCRETE;
        String status = !instance.resetBarrierComplete() ? "RESETTING — unavailable"
                : available ? state.name() + " — JOINABLE" : state.name() + " — FULL / IN GAME";
        return tagged(icon, instance.id(), "&bMatch #" + instance.id(), List.of(
                "&7Status: &f" + status,
                "&7Players: &f" + current + "/" + capacity,
                available ? "&aClick to join this match" : "&cThis match cannot accept players"));
    }

    private ItemStack tagged(Material type, int id, String name, List<String> lore) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.of(name));
        meta.lore(lore.stream().map(Text::of).toList());
        meta.getPersistentDataContainer().set(matchKey, PersistentDataType.INTEGER, id);
        item.setItemMeta(meta);
        return item;
    }

    private ItemStack pane(Material type, String name) {
        ItemStack item = new ItemStack(type);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Text.of(name));
        item.setItemMeta(meta);
        return item;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof Holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player player)) return;
        if (!player.hasPermission("maceroulette.play")) {
            player.sendMessage(plugin.messages().prefixed("admin.no-permission"));
            player.closeInventory();
            return;
        }
        long now = System.currentTimeMillis();
        long previous = lastAction.getOrDefault(player.getUniqueId(), 0L);
        if (now - previous < 350L) return;
        lastAction.put(player.getUniqueId(), now);
        if (event.getRawSlot() < 0 || event.getRawSlot() >= SIZE) return;
        ItemStack clicked = event.getCurrentItem();
        if (clicked == null || clicked.getType().isAir()) return;
        if (clicked.getType() == Material.BARRIER && event.getRawSlot() == 53) {
            player.closeInventory();
            return;
        }
        int page = pages.getOrDefault(player.getUniqueId(), 0);
        if (event.getRawSlot() == 45 && page > 0) {
            open(player, page - 1);
            return;
        }
        int pageCount = Math.max(1, (plugin.matches().selectableInstances().size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (event.getRawSlot() == 51 && page + 1 < pageCount) {
            open(player, page + 1);
            return;
        }
        ItemMeta meta = clicked.getItemMeta();
        if (meta == null) return;
        Integer id = meta.getPersistentDataContainer().get(matchKey, PersistentDataType.INTEGER);
        if (id == null) return;
        if (id == -2) {
            SelectorLeavePolicy.Action action = SelectorLeavePolicy.decide(
                    plugin.matches().isQueued(player), plugin.matches().isParticipant(player));
            switch (action) {
                case LEAVE_QUEUE -> plugin.matches().leave(player);
                case ACTIVE_MATCH_NOTICE -> player.sendMessage(plugin.messages().prefixed("leave.running"));
                case NOT_QUEUED -> player.sendMessage(plugin.messages().prefixed("leave.not-in"));
            }
            player.closeInventory();
            return;
        }
        MatchInstance joined = id < 0 ? plugin.matches().join(player, -1)
                : plugin.matches().joinSpecific(player, id);
        if (joined == null) {
            String key = plugin.matches().selectableInstances().isEmpty()
                    ? "join.no-ready-arenas" : "join.full";
            player.sendMessage(plugin.messages().prefixed(key));
        }
        player.closeInventory();
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder() instanceof Holder) event.setCancelled(true);
    }
}
