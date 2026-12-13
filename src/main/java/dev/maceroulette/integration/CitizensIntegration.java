package dev.maceroulette.integration;

import dev.maceroulette.MaceRoulettePlugin;
import java.lang.reflect.Method;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.EventExecutor;

/** Optional Citizens adapter loaded reflectively; the standalone plugin has no Citizens linkage. */
public final class CitizensIntegration {
    private static final String CITIZENS = "Citizens";
    private static final String RIGHT_CLICK = "net.citizensnpcs.api.event.NPCRightClickEvent";
    private final MaceRoulettePlugin plugin;
    private Plugin citizens;
    private boolean active;

    public CitizensIntegration(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    public void start() {
        citizens = Bukkit.getPluginManager().getPlugin(CITIZENS);
        if (citizens == null || !citizens.isEnabled()) {
            plugin.getLogger().info("[citizens] Optional integration inactive; standalone commands and menu remain available.");
            return;
        }
        try {
            Class<?> rawEvent = Class.forName(RIGHT_CLICK, true, citizens.getClass().getClassLoader());
            Class<? extends Event> eventClass = rawEvent.asSubclass(Event.class);
            Listener listener = new Listener() { };
            EventExecutor executor = (ignored, event) -> handleRightClick(event);
            Bukkit.getPluginManager().registerEvent(eventClass, listener, EventPriority.NORMAL,
                    executor, plugin, true);
            active = true;
            plugin.getLogger().info("[citizens] Optional NPC selector hook active (IDs and UUIDs validated).");
        } catch (Throwable failure) {
            active = false;
            plugin.getLogger().log(Level.WARNING,
                    "[citizens] Could not register optional Citizens click support; core gameplay remains available.",
                    failure);
        }
    }

    public boolean active() { return active; }

    public String bindSelected(Player player) {
        Object npc = selectedNpc(player);
        if (npc == null) return "Citizens is unavailable or no NPC is selected. Select an NPC with Citizens, then retry.";
        try {
            int id = ((Number) invoke(npc, "getId")).intValue();
            UUID uuid = (UUID) invoke(npc, "getUniqueId");
            plugin.getConfig().set("citizens.bindings." + id + ".uuid", uuid.toString());
            plugin.getConfig().set("citizens.bindings." + id + ".enabled", true);
            plugin.saveConfig();
            return "Bound Citizens NPC id=" + id + " uuid=" + uuid + " to the Mace Roulette match selector.";
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.WARNING, "[citizens] Could not bind the selected NPC.", failure);
            return "Could not read the selected NPC's stable ID/UUID; see the server log.";
        }
    }

    public String unbindSelected(Player player) {
        Object npc = selectedNpc(player);
        if (npc == null) return "Citizens is unavailable or no NPC is selected.";
        try {
            int id = ((Number) invoke(npc, "getId")).intValue();
            plugin.getConfig().set("citizens.bindings." + id, null);
            plugin.saveConfig();
            return "Unbound Citizens NPC id=" + id + ".";
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.WARNING, "[citizens] Could not unbind the selected NPC.", failure);
            return "Could not unbind the selected NPC; see the server log.";
        }
    }

    private Object selectedNpc(Player player) {
        if (!active || citizens == null) return null;
        try {
            Object selector = invoke(citizens, "getDefaultNPCSelector");
            return invoke(selector, "getSelected", player);
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.FINE, "[citizens] NPC selection lookup failed.", failure);
            return null;
        }
    }

    private void handleRightClick(Event event) {
        try {
            Object npc = invoke(event, "getNPC");
            int id = ((Number) invoke(npc, "getId")).intValue();
            UUID uuid = (UUID) invoke(npc, "getUniqueId");
            String prefix = "citizens.bindings." + id;
            if (!plugin.getConfig().getBoolean(prefix + ".enabled", false)) return;
            String expected = plugin.getConfig().getString(prefix + ".uuid", "");
            if (!uuid.toString().equalsIgnoreCase(expected)) {
                plugin.getLogger().warning("[citizens] Ignored click for NPC id=" + id
                        + " because its UUID no longer matches the stored binding.");
                return;
            }
            Object clicker = invoke(event, "getClicker");
            if (!(clicker instanceof Player player) || !player.hasPermission("maceroulette.play")) return;
            try { invoke(event, "setCancelled", true); } catch (Throwable ignored) { }
            plugin.selectorMenu().open(player);
        } catch (Throwable failure) {
            plugin.getLogger().log(Level.FINE, "[citizens] Ignored malformed NPC interaction event.", failure);
        }
    }

    private static Object invoke(Object target, String name, Object... args) throws ReflectiveOperationException {
        if (target == null) throw new ReflectiveOperationException("null receiver for " + name);
        for (Method method : target.getClass().getMethods()) {
            if (!method.getName().equals(name) || method.getParameterCount() != args.length) continue;
            Class<?>[] types = method.getParameterTypes();
            boolean match = true;
            for (int i = 0; i < types.length; i++) {
                if (args[i] != null && !types[i].isAssignableFrom(args[i].getClass())
                        && !(types[i].isPrimitive() && args[i] instanceof Boolean && types[i] == boolean.class)) {
                    match = false;
                    break;
                }
            }
            if (!match) continue;
            try {
                return method.invoke(target, args);
            } catch (java.lang.reflect.InvocationTargetException ex) {
                Throwable cause = ex.getCause();
                if (cause instanceof ReflectiveOperationException reflection) throw reflection;
                throw ex;
            }
        }
        throw new NoSuchMethodException(target.getClass().getName() + "." + name);
    }
}
