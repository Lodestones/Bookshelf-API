package gg.lode.bookshelfapi.api;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.Contract;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A utility class that can retrieve a {@link YamlConfiguration} file.
 * If provided, it can also generate the {@link YamlConfiguration} compiled inside the current jar.
 *
 * YAML serialisation is expensive on large files (e.g. 2.3MB files with 11k keys).
 * To avoid main-thread stalls, saves are performed asynchronously on a background
 * executor. Snapshots of the config values are taken before async serialisation
 * to avoid thread-safety issues with YamlConfiguration (which is not thread-safe).
 *
 * @author John Aquino
 */
public class Configuration {
    protected final JavaPlugin plugin;
    protected YamlConfiguration config;
    protected final String filePath;
    private final AtomicBoolean dirty = new AtomicBoolean(false);

    /** Top-level entries that changed since the last save. */
    private final Set<String> dirtyEntries = ConcurrentHashMap.newKeySet();

    /**
     * What the file holds, so a save only needs the entries that changed. Null until something needs
     * it. Only touched by a save, never by the main thread.
     */
    private Map<String, Object> written;

    /**
     * Shared by every configuration, because a thread per file would be one per config a plugin
     * owns. Single-threaded as well as shared, so two saves can never interleave on disk.
     */
    private static final ExecutorService SAVES = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "Bookshelf-Config-Saver");
        thread.setDaemon(true);
        return thread;
    });

    public Configuration(JavaPlugin plugin, String filePath) {
        this.plugin = plugin;
        this.filePath = filePath;
    }

    /**
     * If you do not have the necessary utility methods that {@link Configuration} provides,
     * you can use the {@link YamlConfiguration} to retrieve all the methods it provides.
     *
     * @return the {@link YamlConfiguration} file.
     */
    public YamlConfiguration get() {
        return config;
    }

    public @Nullable ConfigurationSection getSection(@NotNull UUID path) {
        return getConfigurationSection(path.toString());
    }

    public @Nullable ConfigurationSection getSection(@NotNull String path) {
        return getConfigurationSection(path);
    }

    public @NotNull List<Float> getFloatList(@NotNull String path) {
        return config.getFloatList(path);
    }

    public @NotNull List<Double> getDoubleList(@NotNull String path) {
        return config.getDoubleList(path);
    }

    public @Nullable ConfigurationSection getConfigurationSection(@NotNull String path) {
        return config.getConfigurationSection(path);
    }

    public void set(@NotNull UUID path, @Nullable Object value) {
        set(path.toString(), value);
    }

    /**
     * Saves the configuration to disk asynchronously. Serialisation happens off the
     * main thread to avoid blocking on large YAML files.
     *
     * This method is non-blocking. Use {@link #flush(long)} at shutdown to await pending writes.
     */
    public void save() {
        dirty.set(false);
        dirtyEntries.clear();
        File configFile = new File(plugin.getDataFolder() + File.separator + filePath);
        submitSave(configFile);
    }

    /**
     * Marks this configuration as dirty so it will be saved on the next periodic flush.
     * Use this instead of {@link #save()} in event handlers to avoid synchronous disk I/O on the main thread.
     */
    public void markDirty() {
        dirty.set(true);
    }

    /**
     * Marks one entry as changed, so the next {@link #saveIfDirty()} copies that entry and not the
     * whole file. Use this on files with an entry per player. Everything under the same top-level key
     * is saved with it.
     */
    public void markDirty(@NotNull String path) {
        int dot = path.indexOf('.');
        dirtyEntries.add(dot == -1 ? path : path.substring(0, dot));
    }

    /** See {@link #markDirty(String)}. */
    public void markDirty(@NotNull UUID path) {
        markDirty(path.toString());
    }

    /**
     * Saves the configuration to disk only if it has been marked dirty.
     * Serialisation happens asynchronously to avoid blocking the main thread.
     *
     * @return true if a save was initiated, false if the configuration was clean.
     */
    public boolean saveIfDirty() {
        if (dirty.compareAndSet(true, false)) {
            dirtyEntries.clear();
            submitSave(new File(plugin.getDataFolder() + File.separator + filePath));
            return true;
        }
        if (dirtyEntries.isEmpty()) return false;

        // Taken off the list before the copy, so a change made meanwhile goes into the next save.
        Map<String, Object> changes = new LinkedHashMap<>();
        for (String entry : List.copyOf(dirtyEntries)) {
            dirtyEntries.remove(entry);
            changes.put(entry, deepCopy(config.get(entry)));
        }
        File configFile = new File(plugin.getDataFolder() + File.separator + filePath);
        submit(() -> saveChanges(changes, configFile));
        return true;
    }

    /**
     * Flushes and awaits all pending configuration writes. Call this during shutdown
     * to ensure data is not lost.
     *
     * @param timeoutSeconds timeout in seconds to wait for pending writes
     * @return true if all writes completed, false if timeout was exceeded
     */
    public boolean flush(long timeoutSeconds) {
        // A barrier rather than a shutdown: the queue is shared and a configuration saved during
        // disable is ordinary, so shutting the executor down here would reject every save that came
        // after the first plugin to flush.
        try {
            SAVES.submit(() -> {}).get(timeoutSeconds, TimeUnit.SECONDS);
            return true;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException | TimeoutException | RejectedExecutionException failed) {
            return false;
        }
    }

    /** Snapshots on the calling thread, then serialises and writes on the shared one. */
    private void submitSave(File configFile) {
        Map<String, Object> snapshot = snapshot();
        submit(() -> {
            written = snapshot;
            saveSnapshot(snapshot, configFile);
        });
    }

    private static void submit(Runnable save) {
        try {
            SAVES.submit(save);
        } catch (RejectedExecutionException shuttingDown) {
            // Nothing is going to run it, so write it here rather than lose it.
            save.run();
        }
    }

    private void saveChanges(Map<String, Object> changes, File configFile) {
        if (written == null) {
            try {
                YamlConfiguration onDisk = new YamlConfiguration();
                onDisk.load(configFile);
                written = snapshot(onDisk);
            } catch (Exception unreadable) {
                // Saving only the changes would wipe everybody else. Do a full save next time instead.
                dirty.set(true);
                return;
            }
        }
        changes.forEach((entry, value) -> {
            if (value == null) written.remove(entry);
            else written.put(entry, value);
        });
        saveSnapshot(written, configFile);
    }

    /**
     * Takes a deep snapshot of the config values into plain nested LinkedHashMaps.
     * This allows the snapshot to be safely passed to a background executor without
     * risk of ConcurrentModificationException from the main thread mutating the config.
     */
    private Map<String, Object> snapshot() {
        return snapshot(config);
    }

    private static Map<String, Object> snapshot(YamlConfiguration config) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (String key : config.getKeys(false)) {
            Object value = config.get(key);
            result.put(key, deepCopy(value));
        }
        return result;
    }

    /**
     * Recursively copies a value, converting ConfigurationSections to LinkedHashMaps
     * and Lists to ArrayList to ensure the snapshot is mutable and independent.
     */
    private static Object deepCopy(Object value) {
        if (value instanceof ConfigurationSection section) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (String key : section.getKeys(false)) {
                copy.put(key, deepCopy(section.get(key)));
            }
            return copy;
        } else if (value instanceof Map<?, ?> map) {
            Map<String, Object> copy = new LinkedHashMap<>();
            for (Object k : map.keySet()) {
                copy.put(k.toString(), deepCopy(map.get(k)));
            }
            return copy;
        } else if (value instanceof List<?> list) {
            // Every element too: a list of maps is ordinary in a config, and copying only the list
            // leaves those maps shared with the live configuration for the main thread to mutate
            // while this one is being written.
            List<Object> copy = new ArrayList<>(list.size());
            for (Object element : list) copy.add(deepCopy(element));
            return copy;
        } else {
            return value;
        }
    }

    /**
     * Writes a snapshot to disk atomically by writing to a temp file and then moving it.
     * Runs on the background executor to avoid blocking the main thread.
     */
    private void saveSnapshot(Map<String, Object> snapshot, File configFile) {
        try {
            if (configFile.getParentFile() != null && !configFile.getParentFile().exists()) {
                configFile.getParentFile().mkdirs();
            }

            YamlConfiguration newConfig = new YamlConfiguration();
            for (Map.Entry<String, Object> entry : snapshot.entrySet()) {
                newConfig.set(entry.getKey(), entry.getValue());
            }

            // Written beside the real file and moved over it, so a crash partway through leaves the
            // previous save intact rather than a half-written one. This is player data on a server
            // that is being hard-killed.
            File tempFile = new File(configFile.getAbsolutePath() + ".tmp");
            newConfig.save(tempFile);

            Files.move(tempFile.toPath(), configFile.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception err) {
            err.printStackTrace();
        }
    }

    public @NotNull Set<String> getKeys(boolean deep) {
        return config.getKeys(deep);
    }

    public @NotNull Map<String, Object> getValues(boolean deep) {
        return config.getValues(deep);
    }
    
    public void set(@NotNull String path, @Nullable Object value) {
        config.set(path, value);
    }

    public @Nullable List<?> getList(@NotNull String path) {
        return config.getList(path);
    }

    public @Nullable Object get(@NotNull String path) {
        return get(path, null);
    }

    public double getDouble(@NotNull String path) {
        return getDouble(path, 0.0);
    }

    public double getDouble(@NotNull String path, double def) {
        return config.getDouble(path, def);
    }

    public boolean contains(@NotNull String path) {
        return config.contains(path);
    }

    public boolean isSet(@NotNull String path) {
        return config.isSet(path);
    }

    public @NotNull List<Integer> getIntegerList(@NotNull String path) {
        return config.getIntegerList(path);
    }

    public @NotNull List<Long> getLongList(@NotNull String path) {
        return config.getLongList(path);
    }

    public @NotNull List<?> getList(@NotNull String path, @NotNull List<?> def) {
        return config.getList(path, def);
    }

    public boolean isDouble(@NotNull String path) {
        return config.isDouble(path);
    }

    public boolean isInt(@NotNull String path) {
        return config.isInt(path);
    }

    public boolean isLong(@NotNull String path) {
        return config.isLong(path);
    }

    public boolean isBoolean(@NotNull String path) {
        return config.isBoolean(path);
    }

    public boolean isString(@NotNull String path) {
        return config.isString(path);
    }

    public boolean isList(@NotNull String path) {
        return config.isList(path);
    }

    public boolean isConfigurationSection(@NotNull String path) {
        return config.isConfigurationSection(path);
    }

    public boolean isOfflinePlayer(@NotNull String path) {
        return config.isOfflinePlayer(path);
    }

    public boolean isItemStack(@NotNull String path) {
        return config.isItemStack(path);
    }

    public boolean isColor(@NotNull String path) {
        return config.isColor(path);
    }

    public boolean isLocation(@NotNull String path) {
        return config.isLocation(path);
    }

    public boolean isVector(@NotNull String path) {
        return config.isVector(path);
    }

    public void addDefault(@NotNull String path, @Nullable Object value) {
        config.addDefault(path, value);
    }

    public void setDefaults(@NotNull org.bukkit.configuration.Configuration defaults) {
        config.setDefaults(defaults);
    }

    public void setDefaults(@NotNull YamlConfiguration defaults) {
        config.setDefaults(defaults);
    }

    public void setDefaults(@NotNull Configuration defaults) {
        config.setDefaults(defaults.get());
    }

    public void setDefaults(@NotNull File defaults) {
        YamlConfiguration yamlConfiguration = new YamlConfiguration();
        try {
            yamlConfiguration.load(defaults);
        } catch (IOException | InvalidConfigurationException e) {
            e.printStackTrace();
        }
        config.setDefaults(yamlConfiguration);
    }

    @Contract("_, !null -> !null")
    public @Nullable Object get(@NotNull String path, @Nullable Object def) {
        return config.get(path, def);
    }

    public boolean getBoolean(@NotNull String path) {
        return getBoolean(path, false);
    }

    public boolean getBoolean(@NotNull String path, boolean def) {
        return config.getBoolean(path, def);
    }

    public int getInt(@NotNull String path) {
        return getInt(path, 0);
    }

    public int getInt(@NotNull String path, int def) {
        return config.getInt(path, def);
    }

    public @NotNull List<Map<?, ?>> getMapList(@NotNull String path) {
        return config.getMapList(path);
    }

    public @NotNull List<String> getStringList(@NotNull String path) {
        return config.getStringList(path);
    }

    public @Nullable String getString(@NotNull String path) {
        return getString(path, null);
    }

    @Contract("_, !null -> !null")
    public @Nullable String getString(@NotNull String path, @Nullable String def) {
        return config.getString(path, def);
    }

    /**
     * Attempt to read or create the file and plugin folder.
     * Use this method instead of onEnable() for more control over this process.
     *
     * @return true if the configuration was read/created successfully, false otherwise.
     */
    public boolean initialize() {
        return initialize(true, true);
    }

    /**
     * Attempt to read or create the file and plugin folder.
     * Use this method instead of onEnable() for more control over this process.
     *
     * @return true if the configuration was read/created successfully, false otherwise.
     */
    public boolean initialize(boolean loadEmbedded) {
        return initialize(true, loadEmbedded);
    }

    /**
     * Safely attempts to read or create the file. (catches and prints exceptions)
     * Use this method instead of onEnable() for more control over this process.
     *
     * @param tryPluginFolder Whether to attempt to create the plugin folder or not
     * @return true if the configuration was read/created successfully, false otherwise.
     */
    public boolean initialize(boolean tryPluginFolder, boolean loadEmbedded) {
        try {
            return unsafeInitialize(tryPluginFolder, loadEmbedded);
        } catch (Exception var1) {
            var1.printStackTrace();
            return false;
        }
    }

    public boolean unsafeInitialize(boolean tryPluginFolder, boolean loadEmbedded) throws IOException, InvalidConfigurationException {
        config = new YamlConfiguration();

        if (tryPluginFolder) {
            if (!generateFolder(plugin.getDataFolder())) {
                return false;
            }
        }

        File configFile = new File(plugin.getDataFolder() + File.separator + filePath);

        if (!configFile.exists() && loadEmbedded) {
            // Resolve against the plugin's own classloader first: under a cloud
            // loader the Configuration class lives in the loader jar while the
            // embedded defaults live in the impl blob's classloader.
            InputStream in = plugin.getClass().getClassLoader().getResourceAsStream(filePath);
            if (in == null) {
                in = getClass().getClassLoader().getResourceAsStream(filePath);
            }
            if (in == null) {
                throw new IllegalArgumentException("The embedded resource '" + filePath + "' cannot be found");
            }
            try (InputStream stream = in) {
                File parent = configFile.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new IOException("Could not create directory " + parent);
                }
                Files.copy(stream, configFile.toPath());
            }
        }

        config.load(configFile);
        // The file may have been edited by hand, so forget what we thought was in it.
        dirtyEntries.clear();
        submit(() -> written = null);
        return true;
    }

    public boolean generateFolder(File file) {
        if (!file.exists()) {
            return file.mkdir();
        }

        return true;
    }

}
