package dev.maceroulette.game;

import dev.maceroulette.core.BlockPos;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Records the original state of every block the plugin modifies so the world can be restored
 * exactly - nothing outside the managed arena is ever touched, and a crash between "build" and
 * "reset" is recovered on the next start because the journal is persisted.
 */
public final class BlockJournal {

    private static final String HEADER = "# MaceRoulette block journal - delete only after restoring.";

    private final File file;
    private final Logger logger;
    private final Map<Long, Entry> entries = new LinkedHashMap<>();
    private boolean dirty;

    public BlockJournal(File file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    private record Entry(String world, int x, int y, int z, String data) {
    }

    /** Memorises the current state of a block (only the first time it is touched). */
    public void record(Block block) {
        BlockPos pos = new BlockPos(block.getX(), block.getY(), block.getZ());
        long key = pos.key() ^ ((long) block.getWorld().getName().hashCode() << 20);
        if (entries.containsKey(key)) {
            return;
        }
        entries.put(key, new Entry(block.getWorld().getName(), pos.x(), pos.y(), pos.z(),
                block.getBlockData().getAsString()));
        dirty = true;
    }

    public int size() {
        return entries.size();
    }

    public boolean isEmpty() {
        return entries.isEmpty();
    }

    public boolean isDirty() {
        return dirty;
    }

    public void markSaved() {
        dirty = false;
    }

    public void save() {
        saveDurably();
    }

    /** Persists the journal before block mutation so a crash can always recover every changed block. */
    public boolean saveDurably() {
        YamlConfiguration yaml = new YamlConfiguration();
        List<String> list = new ArrayList<>(entries.size());
        for (Entry entry : entries.values()) {
            list.add(entry.world() + ";" + entry.x() + ";" + entry.y() + ";" + entry.z() + ";" + entry.data());
        }
        yaml.set("format", 1);
        yaml.set("count", list.size());
        yaml.set("blocks", list);
        yaml.options().setHeader(List.of(HEADER));
        try {
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                logger.warning("[journal] Could not create directory " + parent);
            }
            yaml.save(file);
            dirty = false;
            return true;
        } catch (IOException ex) {
            logger.severe("[journal] Could not save " + file.getName() + ": " + ex.getMessage());
            return false;
        }
    }

    /** Loads a persisted journal (used to recover from an unclean shutdown). */
    public static BlockJournal load(File file, Logger logger) {
        BlockJournal journal = new BlockJournal(file, logger);
        if (!file.isFile()) {
            return journal;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        List<String> blocks = yaml.getStringList("blocks");
        for (String raw : blocks) {
            String[] parts = raw.split(";", 5);
            if (parts.length != 5) {
                logger.warning("[journal] Skipping malformed entry: " + raw);
                continue;
            }
            try {
                int x = Integer.parseInt(parts[1]);
                int y = Integer.parseInt(parts[2]);
                int z = Integer.parseInt(parts[3]);
                BlockPos pos = new BlockPos(x, y, z);
                long key = pos.key() ^ ((long) parts[0].hashCode() << 20);
                journal.entries.put(key, new Entry(parts[0], x, y, z, parts[4]));
            } catch (NumberFormatException ex) {
                logger.warning("[journal] Skipping malformed entry: " + raw);
            }
        }
        journal.dirty = false;
        return journal;
    }

    /**
     * Restores every recorded block.
     *
     * @return number of blocks restored
     */
    public int restore() {
        int restored = 0;
        Iterator<Map.Entry<Long, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            Entry entry = iterator.next().getValue();
            try {
                World world = Bukkit.getWorld(entry.world());
                if (world == null) {
                    logger.warning("[journal] World '" + entry.world() + "' is not loaded - "
                            + "preserving pending restore at " + entry.x() + "," + entry.y() + "," + entry.z());
                    continue;
                }
                if (!world.isChunkLoaded(entry.x() >> 4, entry.z() >> 4)) {
                    world.loadChunk(entry.x() >> 4, entry.z() >> 4, false);
                }
                Block block = world.getBlockAt(entry.x(), entry.y(), entry.z());
                BlockData data = Bukkit.createBlockData(entry.data());
                block.setBlockData(data, false);
                iterator.remove();
                restored++;
            } catch (Throwable ex) {
                logger.warning("[journal] Could not restore " + entry.x() + "," + entry.y() + ","
                        + entry.z() + "; preserving journal entry: " + ex.getMessage());
            }
        }
        dirty = true;
        return restored;
    }

    public void clear() {
        entries.clear();
        dirty = true;
    }
}
