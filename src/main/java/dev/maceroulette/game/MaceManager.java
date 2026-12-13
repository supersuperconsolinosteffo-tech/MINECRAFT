package dev.maceroulette.game;

import dev.maceroulette.MaceRoulettePlugin;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Vector;

/**
 * The decorative mace in the middle of the arena and the flight animation that carries it from
 * the center to the chosen player.
 *
 * <p>The display is a vanilla {@link ItemDisplay}: it can never be picked up, stolen, dropped or
 * used to deal damage, and it is always removed when the round or the match ends.</p>
 */
public final class MaceManager {

    private final MaceRoulettePlugin plugin;
    private final Set<UUID> displayEntities = new HashSet<>();
    private final Map<String, BukkitTask> tasks = new HashMap<>();
    private ItemDisplay centerDisplay;
    private BukkitTask animationTask;

    public MaceManager(MaceRoulettePlugin plugin) {
        this.plugin = plugin;
    }

    private ItemStack displayItem() {
        return plugin.items().mace();
    }

    /** Places (or re-places) the floating mace above the arena center. */
    public void showCenterDisplay() {
        hideCenterDisplay();
        Location location = plugin.arena().displayLocation();
        if (location.getWorld() == null) {
            return;
        }
        centerDisplay = location.getWorld().spawn(location, ItemDisplay.class, display -> {
            display.setItemStack(displayItem());
            display.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            display.setGravity(false);
            display.setInvulnerable(true);
            display.setPersistent(false);
            display.setVisibleByDefault(false);
            display.setSilent(true);
            display.setGlowing(true);
            display.setRotation(0.0f, 0.0f);
        });
        displayEntities.add(centerDisplay.getUniqueId());
        restrictDisplayAudience(centerDisplay);
        startIdleRotation();
    }

    private void restrictDisplayAudience(ItemDisplay display) {
        for (Player viewer : plugin.getServer().getOnlinePlayers()) {
            if (plugin.ui().isAudience(viewer)) viewer.showEntity(plugin, display);
            else viewer.hideEntity(plugin, display);
        }
    }

    private void startIdleRotation() {
        cancelTask("idle");
        BukkitTask task = plugin.getServer().getScheduler().runTaskTimer(plugin, plugin.bindTask(() -> {
            if (centerDisplay == null || !centerDisplay.isValid()) {
                return;
            }
            float yaw = (centerDisplay.getLocation().getYaw() + 4.0f) % 360.0f;
            centerDisplay.setRotation(yaw, -20.0f);
        }), 1L, 2L);
        tasks.put("idle", task);
    }

    public void hideCenterDisplay() {
        cancelTask("idle");
        if (centerDisplay != null) {
            displayEntities.remove(centerDisplay.getUniqueId());
            if (centerDisplay.isValid()) {
                centerDisplay.remove();
            }
            centerDisplay = null;
        }
    }

    /**
     * Flies the decorative mace from the arena center to the target player.
     *
     * @param target     the real player (never their clone)
     * @param seconds    flight duration
     * @param onComplete run when the mace arrives (item delivery)
     */
    public void animateTo(Player target, double seconds, Runnable onComplete) {
        hideCenterDisplay();
        cancelAnimation();
        Location start = plugin.arena().displayLocation();
        if (start.getWorld() == null || !target.isOnline()) {
            onComplete.run();
            return;
        }
        ItemDisplay display = start.getWorld().spawn(start, ItemDisplay.class, entity -> {
            entity.setItemStack(displayItem());
            entity.setBillboard(org.bukkit.entity.Display.Billboard.FIXED);
            entity.setGravity(false);
            entity.setInvulnerable(true);
            entity.setPersistent(false);
            entity.setVisibleByDefault(false);
            entity.setSilent(true);
            entity.setGlowing(true);
        });
        displayEntities.add(display.getUniqueId());
        restrictDisplayAudience(display);
        final int totalTicks = Math.max(2, (int) Math.round(seconds * 20.0));

        animationTask = plugin.getServer().getScheduler().runTaskTimer(plugin, plugin.bindTask(new Runnable() {
            private int tick;

            @Override
            public void run() {
                if (!display.isValid() || !target.isOnline()) {
                    display.remove();
                    cancelAnimation();
                    onComplete.run();
                    return;
                }
                tick++;
                double progress = Math.min(1.0, tick / (double) totalTicks);
                double eased = easeInOut(progress);
                Location destination = target.getEyeLocation().subtract(0.0, 0.35, 0.0);
                Vector from = start.toVector();
                Vector to = destination.toVector();
                Vector position = from.clone().add(to.clone().subtract(from).multiply(eased));
                // Arc so the mace is clearly visible above the arena while it travels.
                position.add(new Vector(0, Math.sin(Math.PI * eased) * 2.4, 0));
                Location location = new Location(start.getWorld(), position.getX(), position.getY(),
                        position.getZ());
                location.setYaw((float) (tick * 22.0 % 360.0));
                location.setPitch(-25.0f);
                display.teleport(location);
                display.setRotation(location.getYaw(), location.getPitch());
                if (tick % 2 == 0) {
                    plugin.ui().particles(location, Particle.END_ROD, 2, 0.12);
                    plugin.ui().particles(location, Particle.CRIT, 3, 0.2);
                }
                if (tick % 6 == 0) {
                    plugin.ui().sound(location, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1.0f,
                            0.8f + (float) progress * 0.8f);
                }
                if (progress >= 1.0) {
                    display.remove();
                    displayEntities.remove(display.getUniqueId());
                    plugin.ui().sound(destination, Sound.ENTITY_PLAYER_LEVELUP, 1.2f, 1.4f);
                    plugin.ui().particles(destination, Particle.TOTEM_OF_UNDYING, 20, 0.4);
                    cancelAnimation();
                    onComplete.run();
                }
            }
        }), 1L, 1L);
    }

    private static double easeInOut(double t) {
        return t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) / 2;
    }

    public void cancelAnimation() {
        if (animationTask != null) {
            animationTask.cancel();
            animationTask = null;
        }
    }

    private void cancelTask(String key) {
        BukkitTask task = tasks.remove(key);
        if (task != null) {
            task.cancel();
        }
    }

    /** Removes every display this manager created (match end, disable, abort). */
    public void cleanup() {
        cancelAnimation();
        for (BukkitTask task : tasks.values()) {
            task.cancel();
        }
        tasks.clear();
        hideCenterDisplay();
        for (UUID uuid : Set.copyOf(displayEntities)) {
            Entity entity = plugin.getServer().getEntity(uuid);
            if (entity != null && entity.isValid()) {
                entity.remove();
            }
        }
        displayEntities.clear();
        centerDisplay = null;
    }

    public boolean isDisplayEntity(Entity entity) {
        return entity != null && displayEntities.contains(entity.getUniqueId());
    }

    public int displayCount() {
        return displayEntities.size();
    }
}
