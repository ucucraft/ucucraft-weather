package net.ucucraft.weather;

import java.io.File;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import net.ucucraft.weather.api.WeatherApi;
import net.ucucraft.weather.command.WeatherCommand;
import net.ucucraft.weather.fx.Displays;
import net.ucucraft.weather.fx.Fx;
import net.ucucraft.weather.fx.FxTimeline;
import net.ucucraft.weather.fx.PackBuilder;
import net.ucucraft.weather.fx.PackHost;
import net.ucucraft.weather.fx.SkyFx;
import net.ucucraft.weather.player.GrowthListener;
import net.ucucraft.weather.player.PlayerWeather;
import net.ucucraft.weather.world.ClimateSource;
import net.ucucraft.weather.world.DataStore;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.weather.ThunderChangeEvent;
import org.bukkit.event.weather.WeatherChangeEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

public final class WeatherPlugin extends JavaPlugin implements Listener {
    private WeatherService service;
    private PlayerWeather players;
    private GrowthListener growth;
    private Fx fx;
    private net.ucucraft.weather.world.ShoreIce ice;
    private net.ucucraft.weather.world.RainContact rain;
    private Runnable clearMap;
    private WeatherCommand command;
    private net.ucucraft.weather.player.Gear gear;
    private net.ucucraft.weather.worldevents.WorldEvents worldEvents;

    /** Scheduled world events (the Blight), or null while the old UcucraftWorldEvents plugin runs them. */
    public net.ucucraft.weather.worldevents.WorldEvents worldEvents() {
        return worldEvents;
    }

    /** Season and weather items, or null without UcucraftItems. */
    public net.ucucraft.weather.player.Gear gear() {
        return gear;
    }

    /** The /climate weather screen, as the almanac opens it. */
    public void openWeather(org.bukkit.entity.Player player) {
        if (command != null) command.openWeather(player);
    }
    private final Lang lang = new Lang(this);
    private net.ucucraft.weather.player.SeasonLine seasonLine;
    private final List<BukkitTask> tasks = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        for (String name : List.of("climate.yml", "events.yml"))
            if (!new File(getDataFolder(), name).exists()) saveResource(name, false);
        Settings settings = load();
        var climate = ClimateSource.create(getLogger(), settings.fallbackBelt);
        service = new WeatherService(settings, climate, new DataStore(new File(getDataFolder(), "data.yml"), getLogger()), getLogger());
        fx = new Fx(this, new PackHost(getLogger()), new Displays(this), new SkyFx(WeatherBootstrap.loadedLayout()));
        service.fx(fx);
        configureFx(settings);
        fx.pack().build(new File(getDataFolder(), "UcucraftWeather-Pack.zip").toPath(),
            Math.clamp(settings.events.getInt("events.aurora.curtains.count", PackBuilder.AURORA_PANELS),
                1, PackBuilder.MAX_AURORA_PANELS));
        if (!fx.sky().active())
            getLogger().warning("The fog and sky data pack is not loaded, so fog, eclipse, blood moon and aurora skies are off. "
                + "Restart the server once (the plugin's bootstrap registers it before worlds load).");
        players = new PlayerWeather(service, new NamespacedKey(this, "wind"));
        if (getServer().getPluginManager().getPlugin("UcucraftItems") != null) {
            gear = new net.ucucraft.weather.player.Gear(this);
            players.gear(gear);
            getServer().getPluginManager().registerEvents(gear, this);
        }
        growth = new GrowthListener(service);
        var pm = getServer().getPluginManager();
        pm.registerEvents(players, this);
        pm.registerEvents(service.fluids(), this);
        ice = new net.ucucraft.weather.world.ShoreIce(service);
        pm.registerEvents(ice, this);
        rain = new net.ucucraft.weather.world.RainContact(service);
        pm.registerEvents(rain, this);
        for (var world : getServer().getWorlds())
            for (var chunk : world.getLoadedChunks()) {
                service.fluids().resume(chunk);
                ice.resume(chunk);
            }
        pm.registerEvents(growth, this);
        pm.registerEvents(service.events(), this);
        pm.registerEvents(this, this);
        pm.registerEvents(fx.pack(), this);
        pm.registerEvents(fx.displays(), this);
        var events = new net.ucucraft.weather.worldevents.WorldEvents(this);
        if (events.enable()) worldEvents = events;
        seasonLine = new net.ucucraft.weather.player.SeasonLine(this);
        command = new WeatherCommand(this);
        registerCommand("climate", "Local weather, the season line and admin test commands.", List.of(), command);
        getServer().getServicesManager().register(WeatherApi.class, new ApiImpl(service), this, ServicePriority.Normal);
        if (pm.isPluginEnabled("PlaceholderAPI")) {
            new net.ucucraft.weather.integration.Placeholders(this).register();
            getLogger().info("PlaceholderAPI placeholders registered (%climate_...%).");
        }
        service.loadWorlds();
        // The server-side eclipse darkness; also resets a clock left dark by a crash.
        if (WeatherBootstrap.loadedLayout() != null) service.events().clock(net.ucucraft.weather.fx.EventClock.find(getLogger()));
        // Grass and leaf colours: the pack's shaders follow this clock.
        if (WeatherBootstrap.loadedLayout() != null) service.seasonClock(net.ucucraft.weather.fx.SeasonClock.find(getLogger()));
        for (var w : service.worlds())
            if (w.world.getFullTime() > FxTimeline.BASE - 50_000_000L)
                getLogger().warning(w.world.getName() + " is close to the clock range used for per-player fog (full time "
                    + w.world.getFullTime() + "); fog may show at the wrong times.");
        schedule();
    }

    private void configureFx(Settings settings) {
        fx.pack().configure(getConfig().getConfigurationSection("resource-pack"));
        fx.sky().configure(settings.fog.enabled(), settings.fog.sky());
        var layout = fx.sky().layout();
        if (layout != null && (!layout.fogKeys().equals(List.copyOf(settings.fog.profiles().keySet()))
                || layout.levels() != settings.fog.levels()))
            getLogger().warning("Fog profiles changed since startup; new or renamed profiles show after a restart.");
    }

    private Settings load() {
        reloadConfig();
        lang.load(getConfig().getString("language", "en"));
        return new Settings(getConfig(), yaml("climate.yml"), yaml("events.yml"), getLogger());
    }

    /** Loads a data-folder file, with the bundled copy as defaults for missing keys. */
    private YamlConfiguration yaml(String name) {
        var yaml = YamlConfiguration.loadConfiguration(new File(getDataFolder(), name));
        var bundled = getResource(name);
        if (bundled != null) yaml.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(bundled, StandardCharsets.UTF_8)));
        yaml.options().copyDefaults(true);
        return yaml;
    }

    private void schedule() {
        tasks.forEach(BukkitTask::cancel);
        tasks.clear();
        Settings.Performance perf = service.settings().performance;
        var scheduler = getServer().getScheduler();
        tasks.add(scheduler.runTaskTimer(this, ice::tick, 20, 20));
        tasks.add(scheduler.runTaskTimer(this, rain::tick, 8, net.ucucraft.weather.world.RainContact.INTERVAL));
        if (clearMap != null) clearMap.run();
        clearMap = null;
        if (getConfig().getBoolean("dynmap.enabled", true) && getServer().getPluginManager().isPluginEnabled("dynmap")) {
            try {
                var overlay = new net.ucucraft.weather.integration.DynmapOverlay(this);
                clearMap = overlay::clear;
                long interval = 20L * Math.clamp(getConfig().getInt("dynmap.refresh-seconds", 10), 3, 300);
                tasks.add(scheduler.runTaskTimer(this, overlay, 20, interval));
                if (getConfig().getBoolean("dynmap.field.enabled", true)) {
                    var field = net.ucucraft.weather.integration.DynmapWeatherField.create(this,
                        getServer().getPluginManager().getPlugin("dynmap"));
                    if (field != null) tasks.add(scheduler.runTaskTimer(this, field, 40, 1));
                }
            } catch (LinkageError ex) {
                getLogger().warning("Dynmap API unavailable: " + ex);
            }
        }
        tasks.add(scheduler.runTaskTimer(this, service::tickAtmosphere, perf.atmosphereInterval(), perf.atmosphereInterval()));
        tasks.add(scheduler.runTaskTimer(this, players::update, 5, perf.playerInterval()));
        long hud = Math.clamp(getConfig().getLong("hud.interval", 20), 5, 40);
        tasks.add(scheduler.runTaskTimer(this, seasonLine, 9, hud));
        tasks.add(scheduler.runTaskTimer(this, players::updateSky, 6, 2));
        tasks.add(scheduler.runTaskTimer(this, players::particles, 7, perf.particleInterval()));
        tasks.add(scheduler.runTaskTimer(this, service.fluids()::tick, 4, 5));
        tasks.add(scheduler.runTaskTimer(this, service.fluids()::drainVents, 1, 1));
        tasks.add(scheduler.runTaskTimer(this, service.events()::tick, 3, net.ucucraft.weather.event.EventManager.TICK));
    }

    public void reload() {
        Settings settings = load();
        command.closeMenus();
        service.reload(settings);
        configureFx(settings);
        growth.clearCache();
        schedule();
    }

    @Override
    public void onDisable() {
        if (command != null) command.closeMenus();
        if (worldEvents != null) worldEvents.disable();
        tasks.forEach(BukkitTask::cancel);
        if (clearMap != null) clearMap.run();
        if (service != null) {
            service.events().stopAll();
            service.data().saveIfDirty();
        }
        if (players != null) players.clearAll();
        if (fx != null) {
            fx.displays().removeAll();
            fx.pack().stop();
        }
    }

    public WeatherService service() {
        return service;
    }

    public Lang lang() {
        return lang;
    }

    public net.ucucraft.weather.player.SeasonLine seasonLine() {
        return seasonLine;
    }

    public PlayerWeather players() {
        return players;
    }

    public GrowthListener growth() {
        return growth;
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR, ignoreCancelled = true)
    public void onWorldUnload(org.bukkit.event.world.WorldUnloadEvent event) {
        service.unload(event.getWorld());
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        service.loadWorlds();
    }

    /** Global weather stays clear in simulated worlds; players see local weather instead. */
    @EventHandler(ignoreCancelled = true)
    public void onWeather(WeatherChangeEvent event) {
        if (service.settings().controlWorldWeather && event.toWeatherState() && service.of(event.getWorld()) != null
                && event.getCause() != WeatherChangeEvent.Cause.COMMAND)
            event.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onThunder(ThunderChangeEvent event) {
        if (service.settings().controlWorldWeather && event.toThunderState() && service.of(event.getWorld()) != null
                && event.getCause() != ThunderChangeEvent.Cause.COMMAND)
            event.setCancelled(true);
    }
}
