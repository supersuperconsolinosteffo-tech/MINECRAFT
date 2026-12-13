package dev.maceroulette.ui;

import dev.maceroulette.config.Messages;
import dev.maceroulette.core.ConfigModel;
import dev.maceroulette.util.Text;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * All player facing feedback (chat, action bar, titles, boss bar, sounds, particles) in one place
 * so the game logic stays readable and every message is configurable.
 */
public final class UIManager {

    private final JavaPlugin plugin;
    private final Messages messages;
    private ConfigModel config;
    private BossBar bossBar;
    private String bossBarText = "";
    private java.util.function.Predicate<Player> audience = player -> true;

    public UIManager(JavaPlugin plugin, Messages messages, ConfigModel config) {
        this.plugin = plugin;
        this.messages = messages;
        this.config = config;
    }

    public void applyConfig(ConfigModel config) {
        this.config = config;
    }

    public Messages messages() {
        return messages;
    }

    /** Restricts match-wide output to players owned by this match runtime. */
    public void setAudience(java.util.function.Predicate<Player> audience) {
        this.audience = audience == null ? player -> false : audience;
    }

    public boolean isAudience(Player player) {
        return player != null && audience.test(player);
    }

    // ------------------------------------------------------------------ chat

    public void broadcast(String key, String... placeholders) {
        Component message = messages.prefixed(key, placeholders);
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player)) player.sendMessage(message);
        }
        plugin.getServer().getConsoleSender().sendMessage(message);
    }

    /** Sends an already rendered component to every player and the console. */
    public void broadcastRaw(net.kyori.adventure.text.Component message) {
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player)) player.sendMessage(message);
        }
        plugin.getServer().getConsoleSender().sendMessage(message);
    }

    public void send(Player player, String key, String... placeholders) {
        player.sendMessage(messages.prefixed(key, placeholders));
    }

    public void sendRaw(Player player, String legacyText) {
        player.sendMessage(Text.of(legacyText));
    }

    public void actionBar(Player player, String key, String... placeholders) {
        player.sendActionBar(messages.component(key, placeholders));
    }

    public void actionBarRaw(Player player, String legacyText) {
        player.sendActionBar(Text.of(legacyText));
    }

    // ------------------------------------------------------------------ titles

    public void title(Player player, String titleKey, String subtitleKey, String... placeholders) {
        Component main = messages.component(titleKey, placeholders);
        Component sub = messages.component(subtitleKey, placeholders);
        player.showTitle(Title.title(main, sub, Title.Times.times(ticks(5), ticks(45), ticks(10))));
    }

    public void title(Player player, String titleKey, String subtitleKey, int fadeInTicks, int stayTicks,
                      int fadeOutTicks, String... placeholders) {
        Component main = messages.component(titleKey, placeholders);
        Component sub = messages.component(subtitleKey, placeholders);
        player.showTitle(Title.title(main, sub,
                Title.Times.times(ticks(fadeInTicks), ticks(stayTicks), ticks(fadeOutTicks))));
    }

    static java.time.Duration ticks(int ticks) {
        return java.time.Duration.ofMillis(Math.max(0, ticks) * 50L);
    }

    // ------------------------------------------------------------------ boss bar

    public void showBossBar(Player player, String text) {
        if (!config.bossBarEnabled) {
            return;
        }
        if (bossBar == null) {
            bossBar = BossBar.bossBar(Text.of(text), 1.0f, BossBar.Color.BLUE, BossBar.Overlay.PROGRESS);
            bossBarText = text;
        } else if (!bossBarText.equals(text)) {
            bossBar.name(Text.of(text));
            bossBarText = text;
        }
        player.showBossBar(bossBar);
    }

    public void updateBossBar(String text, float progress) {
        if (!config.bossBarEnabled || bossBar == null) {
            return;
        }
        if (!bossBarText.equals(text)) {
            bossBar.name(Text.of(text));
            bossBarText = text;
        }
        bossBar.progress(Math.max(0.0f, Math.min(1.0f, progress)));
    }

    public void hideBossBar(Player player) {
        if (bossBar != null) {
            player.hideBossBar(bossBar);
        }
    }

    public void hideBossBarAll() {
        if (bossBar == null) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player)) player.hideBossBar(bossBar);
        }
    }

    public boolean hasBossBar() {
        return bossBar != null;
    }

    public void destroyBossBar() {
        hideBossBarAll();
        bossBar = null;
        bossBarText = "";
    }

    // ------------------------------------------------------------------ sound & particles

    public void sound(Player player, Sound sound, float volume, float pitch) {
        if (config.soundsEnabled) {
            player.playSound(player.getLocation(), sound, volume, pitch);
        }
    }

    public void sound(Location location, Sound sound, float volume, float pitch) {
        if (!config.soundsEnabled || location == null || location.getWorld() == null) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player) && player.getWorld().equals(location.getWorld())) {
                player.playSound(location, sound, volume, pitch);
            }
        }
    }

    public void particles(Location location, Particle particle, int count, double spread) {
        if (!config.particlesEnabled || location == null || location.getWorld() == null) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player) && player.getWorld().equals(location.getWorld())) {
                player.spawnParticle(particle, location, count, spread, spread, spread, 0.0);
            }
        }
    }

    public void particles(Location location, Particle particle, int count, double ox, double oy, double oz, double extra) {
        if (!config.particlesEnabled || location == null || location.getWorld() == null) return;
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (audience.test(player) && player.getWorld().equals(location.getWorld())) {
                player.spawnParticle(particle, location, count, ox, oy, oz, extra);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    /** Sends the swap indicator to a player's action bar (READY / USED). */
    public void swapIndicator(Player player, boolean used) {
        if (!config.swapEnabled) {
            return;
        }
        player.sendActionBar(messages.component(used ? "swap.used-bar" : "swap.ready"));
    }

    public void raw(Supplier<String> supplier, java.util.function.Consumer<String> consumer) {
        consumer.accept(supplier.get());
    }

    public Map<String, String> emptyPlaceholders() {
        return new HashMap<String, String>();
    }

    public UUID id(Player player) {
        return player.getUniqueId();
    }
}
