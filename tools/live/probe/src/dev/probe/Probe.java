package dev.probe;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

/** Throw-away diagnostic plugin: logs what the server really reports for attacks and item use. */
public final class Probe extends JavaPlugin implements Listener {
    private void log(String s) { getLogger().info("[probe] " + s); }

    @Override public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        getCommand("addskin").setExecutor((sender, cmd, label, args) -> {
            Player p = Bukkit.getPlayerExact(args[0]);
            if (p == null) { sender.sendMessage("no such player"); return true; }
            try {
                Object handle = p.getClass().getMethod("getHandle").invoke(p);
                Object profile = handle.getClass().getMethod("getGameProfile").invoke(handle);
                Object properties = profile.getClass().getMethod("getProperties").invoke(profile);
                Class<?> propertyClass = Class.forName("com.mojang.authlib.properties.Property");
                Object property = propertyClass.getConstructor(String.class, String.class, String.class)
                        .newInstance("textures", args.length > 1 ? args[1] : "dGVzdA==", "probe-signature");
                // Clear whatever `textures` entries the profile already has first. A real Mojang
                // profile carries exactly one, but authlib's PropertyMap *appends* on put() instead
                // of replacing, so calling /addskin twice left the profile with two entries - and
                // the clone then wore the first (oldest) one while the test compared against the
                // newest. That looked like a plugin skin bug; it was this harness.
                try {
                    Object existing = properties.getClass().getMethod("get", Object.class)
                            .invoke(properties, "textures");
                    if (existing instanceof java.util.Collection<?> entries) {
                        entries.clear();
                    }
                } catch (Throwable ignored) {
                    // older shapes: fall through, the put() below still stores the value
                }
                java.lang.reflect.Method put;
                try {
                    put = properties.getClass().getMethod("put", String.class, propertyClass);
                } catch (NoSuchMethodException ignored) {
                    put = properties.getClass().getMethod("put", Object.class, Object.class);
                }
                put.invoke(properties, "textures", property);
                Object current = properties.getClass().getMethod("get", Object.class)
                        .invoke(properties, "textures");
                log("injected textures property for " + p.getName() + " -> " + current);
                sender.sendMessage("injected for " + p.getName());
            } catch (Throwable t) {
                log("inject failed: " + t);
                sender.sendMessage("failed: " + t);
            }
            return true;
        });
        // Removes the injected textures property again, so a suite can prove the difference between
        // "something supplied a skin" and "nothing at all".
        getCommand("clearsskin").setExecutor((sender, cmd, label, args) -> {
            Player p = Bukkit.getPlayerExact(args[0]);
            if (p == null) { sender.sendMessage("no such player"); return true; }
            try {
                Object handle = p.getClass().getMethod("getHandle").invoke(p);
                Object profile = handle.getClass().getMethod("getGameProfile").invoke(handle);
                Object properties = profile.getClass().getMethod("getProperties").invoke(profile);
                properties.getClass().getMethod("removeAll", Object.class).invoke(properties, "textures");
                log("cleared textures for " + p.getName());
                sender.sendMessage("cleared for " + p.getName());
            } catch (Throwable t) {
                log("clear failed: " + t);
                sender.sendMessage("failed: " + t);
            }
            return true;
        });
        log("ready");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onDamage(EntityDamageByEntityEvent e) {
        String attacker = e.getDamager() instanceof Player p ? p.getName() : e.getDamager().getType().name();
        Player pa = e.getDamager() instanceof Player p ? p : null;
        String extra = "";
        if (pa != null) {
            ItemStack hand = pa.getInventory().getItemInMainHand();
            extra = " fall=" + String.format("%.2f", pa.getFallDistance())
                  + " onGround=" + pa.isOnGround()
                  + " gliding=" + pa.isGliding()
                  + " inWater=" + pa.isInWater()
                  + " inLava=" + pa.isInLava()
                  + " levitation=" + pa.hasPotionEffect(org.bukkit.potion.PotionEffectType.LEVITATION)
                  + " hand=" + (hand == null ? "air" : hand.getType())
                  + " cooldown=" + String.format("%.2f", pa.getAttackCooldown())
                  + " sprint=" + pa.isSprinting();
        }
        log("DAMAGE victim=" + e.getEntity().getType() + "(" + name(e.getEntity()) + ")"
            + " damager=" + attacker
            + " cause=" + e.getCause()
            + " critical=" + e.isCritical()
            + " damage=" + String.format("%.2f", e.getDamage())
            + " final=" + String.format("%.2f", e.getFinalDamage())
            + " type=" + damageType(e)
            + " cancelled=" + e.isCancelled()
            + extra);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onAnyDamage(EntityDamageEvent e) {
        if (e instanceof EntityDamageByEntityEvent) return;
        log("ENVDMG victim=" + name(e.getEntity()) + " cause=" + e.getCause()
            + " damage=" + String.format("%.2f", e.getDamage()) + " type=" + damageType(e)
            + " cancelled=" + e.isCancelled());
    }

    private String damageType(EntityDamageEvent e) {
        try {
            org.bukkit.damage.DamageSource src = e.getDamageSource();
            if (src == null || src.getDamageType() == null) return "?";
            return src.getDamageType().getKey().toString();
        } catch (Throwable t) { return "err:" + t.getClass().getSimpleName(); }
    }

    private String name(Entity e) { return e instanceof Player p ? p.getName() : e.getType().name(); }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onInteract(PlayerInteractEvent e) {
        ItemStack item = e.getItem();
        if (item == null && e.getAction() != org.bukkit.event.block.Action.PHYSICAL) return;
        if (item != null && item.getType() != Material.WIND_CHARGE && item.getType() != Material.MACE) return;
        log("INTERACT player=" + e.getPlayer().getName()
            + " action=" + e.getAction()
            + " hand=" + e.getHand()
            + " item=" + (item == null ? "null" : item.getType())
            + " block=" + (e.getClickedBlock() == null ? "air" : e.getClickedBlock().getType())
            + " pitch=" + String.format("%.1f", e.getPlayer().getLocation().getPitch())
            + " yaw=" + String.format("%.1f", e.getPlayer().getLocation().getYaw())
            + " eye=" + String.format("%.2f", e.getPlayer().getEyeLocation().getY())
            + " useItem=" + e.useItemInHand()
            + " useBlock=" + e.useInteractedBlock()
            + " cancelled=" + e.isCancelled());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onLaunch(ProjectileLaunchEvent e) {
        Object shooter = e.getEntity().getShooter();
        log("LAUNCH type=" + e.getEntity().getType()
            + " shooter=" + (shooter == null ? "none" : shooter.toString())
            + " cancelled=" + e.isCancelled());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSwing(PlayerAnimationEvent e) {
        Player p = e.getPlayer();
        log("SWING player=" + p.getName() + " type=" + e.getAnimationType()
            + " hand=" + p.getInventory().getItemInMainHand().getType()
            + " fall=" + String.format("%.2f", p.getFallDistance()));
    }
}
