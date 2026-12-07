package dev.maceroulette.config;

import dev.maceroulette.core.ConfigModel;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Loads, validates and reloads {@code config.yml}.
 * Invalid values produce a warning in the console and fall back to a safe default instead of
 * aborting the load - a running server must never break because of a typo in a config file.
 */
public final class ConfigManager {

    private final JavaPlugin plugin;
    private final Logger logger;
    private ConfigModel model;

    public ConfigManager(JavaPlugin plugin) {
        this.plugin = plugin;
        this.logger = plugin.getLogger();
    }

    /** Loads config.yml, writing the bundled default file when it does not exist yet. */
    public ConfigModel load() {
        plugin.saveDefaultConfig();
        plugin.reloadConfig();
        FileConfiguration config = plugin.getConfig();
        List<String> warnings = new ArrayList<>();
        ConfigModel loaded = ConfigModel.load(new BukkitConfigSource(config), warnings);
        for (String warning : warnings) {
            logger.warning("[config] " + warning);
        }
        if (!warnings.isEmpty()) {
            logger.warning("[config] " + warnings.size() + " configuration issue(s) were corrected; see details above.");
        }
        this.model = loaded;
        return loaded;
    }

    public ConfigModel model() {
        return model;
    }

    /** Reads an auxiliary yaml file located in the plugin data folder. */
    public YamlConfiguration readYaml(String fileName) {
        File file = new File(plugin.getDataFolder(), fileName);
        return YamlConfiguration.loadConfiguration(file);
    }
}
