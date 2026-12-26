package net.ucucraft.weather.worldevents;

import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import java.time.Instant;
import java.time.ZoneId;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.logging.Level;
import java.util.random.RandomGenerator;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import net.ucucraft.weather.worldevents.command.WorldEventsCommand;
import net.ucucraft.weather.worldevents.config.ConfigManager;
import net.ucucraft.weather.worldevents.event.StopReason;
import net.ucucraft.weather.worldevents.event.WorldEvent;
import net.ucucraft.weather.worldevents.event.WorldEventContext;
import net.ucucraft.weather.worldevents.event.WorldEventManager;
import net.ucucraft.weather.worldevents.event.WorldEventRegistry;
import net.ucucraft.weather.worldevents.events.endstone.BlightService;
import net.ucucraft.weather.worldevents.events.endstone.BlightSettings;
import net.ucucraft.weather.worldevents.events.endstone.EndstoneBlightEvent;
import net.ucucraft.weather.worldevents.events.rift.NetherRiftEvent;
import net.ucucraft.weather.worldevents.events.rift.RiftService;
import net.ucucraft.weather.worldevents.events.rift.RiftSettings;
import net.ucucraft.weather.worldevents.lang.LangManager;
import net.ucucraft.weather.worldevents.schedule.EventSchedule;
import net.ucucraft.weather.worldevents.schedule.EventScheduler;
import net.ucucraft.weather.worldevents.schedule.ScheduleFactory;
import org.bukkit.Server;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Scheduled world events such as the Enderstone Blight, part of Weather since the separate
 * UcucraftWorldEvents plugin was folded in. Its files live in {@code plugins/UcucraftWeather/world-events/}.
 */
@SuppressWarnings("UnstableApiUsage")
public final class WorldEvents implements Listener {

    /** The folder under Weather's data folder; also the name of the bundled resources folder. */
    public static final String FOLDER = "world-events";
    private static final String OLD_PLUGIN = "UcucraftWorldEvents";

    private final WorldEventRegistry registry = new WorldEventRegistry();
    private final RandomGenerator random = RandomGenerator.getDefault();
    private final ScheduleFactory scheduleFactory = new ScheduleFactory(random);

    private ConfigManager configManager;
    private LangManager lang;
    private WorldEventManager manager;
    private EventScheduler scheduler;
    private BukkitTask task;
    private BlightService blightService;
    private RiftService riftService;
    private final JavaPlugin host;
    private final java.io.File folder;

    private final java.util.function.Supplier<net.ucucraft.weather.fx.Fx> fx;

    public WorldEvents(JavaPlugin host, java.util.function.Supplier<net.ucucraft.weather.fx.Fx> fx) {
        this.fx = fx;
        this.host = host;
        this.folder = new java.io.File(host.getDataFolder(), FOLDER);
    }

    /**
     * Starts the events, unless the old standalone plugin is still installed (then it keeps
     * running them and this returns false). Call from the host's onEnable.
     */
    public boolean enable() {
        if (host.getServer().getPluginManager().getPlugin(OLD_PLUGIN) != null) {
            host.getLogger().warning(OLD_PLUGIN + " is installed: Weather now runs world events itself. Remove "
                    + OLD_PLUGIN + " from plugins/ and restart; its folder is copied to " + folder + " on the next start.");
            return false;
        }
        migrate();
        configManager = new ConfigManager(host, folder);
        configManager.reload();

        lang = new LangManager(host, folder);
        lang.reload(configManager.language(), configManager.prefixEnabled());

        blightService = new BlightService(host, folder, lang, random);
        riftService = new RiftService(host, folder, lang, random, fx);

        getServer().getPluginManager().registerEvents(this, host);
        registerEventTypes();
        load();

        host.getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar()
                .register(WorldEventsCommand.build(this), "UCUCraft world events", List.of("wevent")));

        getServer().getScheduler().runTaskLater(host, () -> blightService.recover(blightBackupDirectories()), 1L);
        getServer().getScheduler().runTaskLater(host, riftService::recover, 1L);
        return true;
    }

    /** Copies the old plugin's folder (config, language files, Blight backups) on the first start. */
    private void migrate() {
        java.io.File old = new java.io.File(host.getDataFolder().getParentFile(), OLD_PLUGIN);
        if (folder.exists() || !old.isDirectory()) return;
        try (var paths = java.nio.file.Files.walk(old.toPath())) {
            for (var from : paths.toList()) {
                var to = folder.toPath().resolve(old.toPath().relativize(from).toString());
                if (java.nio.file.Files.isDirectory(from)) java.nio.file.Files.createDirectories(to);
                else java.nio.file.Files.copy(from, to);
            }
            host.getLogger().info("Copied " + old + " to " + folder + ". The old folder can be deleted.");
        } catch (java.io.IOException e) {
            host.getLogger().log(Level.SEVERE, "Could not copy " + old + " to " + folder, e);
        }
    }

    public java.util.logging.Logger getLogger() {
        return host.getLogger();
    }

    public Server getServer() {
        return host.getServer();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent join) {
        var player = join.getPlayer();
        getServer().getScheduler().runTask(host, () -> {
            if (!player.isOnline()) return;
            var now = Instant.now();
            for (WorldEvent event : manager.events()) event.notifyJoin(player, now);
            riftService.sendUpcoming(player);
        });
    }

    public void disable() {
        if (task != null) {
            task.cancel();
            task = null;
        }
        if (manager != null) {
            manager.unload(StopReason.SHUTDOWN);
        }
        if (riftService != null) {
            riftService.shutdown();
        }
        if (blightService != null) {
            blightService.drainOnDisable(20_000L);
        }
    }

    /** Built-in event types are registered here; third parties can use {@link #registry()}. */
    private void registerEventTypes() {
        registry.register("endstone-blight", (id, context, config) ->
                new EndstoneBlightEvent(id, context, config, blightService));
        registry.register("nether-rift", (id, context, config) ->
                new NetherRiftEvent(id, context, config, riftService));
    }

    /** Every {@code endstone-blight} event's configured backup directory, so recovery on startup
     *  checks all of them even if an event was later removed or renamed. */
    private Set<String> blightBackupDirectories() {
        Set<String> directories = new HashSet<>();
        for (String id : configManager.eventIds()) {
            ConfigurationSection section = configManager.event(id);
            if (section == null) {
                continue;
            }
            String type = section.getString("type", id).toLowerCase(Locale.ROOT);
            if (!type.equals("endstone-blight")) {
                continue;
            }
            BlightSettings settings = BlightSettings.parse(section.getConfigurationSection("settings"), getLogger());
            directories.add(settings.backup().directory());
        }
        if (directories.isEmpty()) {
            directories.add("blight");
        }
        return directories;
    }

    public void reload() {
        if (manager != null) {
            manager.unload(StopReason.RELOAD);
        }
        configManager.reload();
        lang.reload(configManager.language(), configManager.prefixEnabled());
        load();
    }

    /** The first {@code nether-rift} entry's settings, enabled or not: its portal ban holds either way. */
    private RiftSettings riftRules() {
        for (String id : configManager.eventIds()) {
            ConfigurationSection section = configManager.event(id);
            if (section != null && section.getString("type", id).equalsIgnoreCase("nether-rift")) {
                return RiftSettings.parse(section.getConfigurationSection("settings"));
            }
        }
        return null;
    }

    private void load() {
        riftService.configure(riftRules());
        ZoneId zone = configManager.zone();
        manager = new WorldEventManager(registry, configManager, new WorldEventContext(host, lang, random, zone));
        scheduler = new EventScheduler(manager, new java.io.File(folder, "schedule.yml"), getLogger());
        manager.load();

        for (WorldEvent event : manager.events()) {
            scheduler.install(event.id(), buildSchedule(event.id()));
        }
        scheduler.restore();
        restartTask();
    }

    /** Rebuilds an event's schedule from config and re-arms it. */
    public void installSchedule(String id) {
        scheduler.install(id, buildSchedule(id));
        scheduler.save();
    }

    private EventSchedule buildSchedule(String id) {
        try {
            return scheduleFactory.create(configManager.schedule(id), configManager.zone());
        } catch (RuntimeException e) {
            getLogger().log(Level.WARNING, "Invalid schedule for event '" + id + "', falling back to manual", e);
            return EventSchedule.NONE;
        }
    }

    private void restartTask() {
        if (task != null) {
            task.cancel();
        }
        int interval = configManager.tickInterval();
        task = getServer().getScheduler().runTaskTimer(host, () -> {
            scheduler.tick();
            Instant now = Instant.now();
            for (WorldEvent event : manager.events()) {
                event.upcoming(scheduler.nextRun(event.id()).map(at -> java.time.Duration.between(now, at))
                        .orElse(java.time.Duration.ofDays(3650)));
            }
            manager.tick();
        }, interval, interval);
    }

    public WorldEventRegistry registry() {
        return registry;
    }

    public WorldEventManager manager() {
        return manager;
    }

    public EventScheduler scheduler() {
        return scheduler;
    }

    public ConfigManager configManager() {
        return configManager;
    }

    public LangManager lang() {
        return lang;
    }
}
