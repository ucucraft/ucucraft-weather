package net.ucucraft.weather;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import net.kyori.adventure.text.Component;
import net.ucucraft.weather.fx.FxConfig;
import net.ucucraft.weather.fx.FxTimeline;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Runs before the server loads its data packs. Writes the fog and sky timelines generated from
 * config.yml's fog profiles into the data folder and registers them as a data pack, so real
 * fog works from the first start. Profile colours and distances take effect on restart.
 */
public final class WeatherBootstrap implements PluginBootstrap {
    /** The layout the server loaded this run, or null if the pack could not be written. */
    private static volatile FxTimeline.Layout loaded;

    public static FxTimeline.Layout loadedLayout() {
        return loaded;
    }

    @Override
    public void bootstrap(BootstrapContext context) {
        var log = context.getLogger();
        Path data = context.getDataDirectory(), pack = data.resolve("datapack");
        try {
            YamlConfiguration config = config(data, "config.yml");
            if (!config.getBoolean("fog.enabled", true) && !config.getBoolean("sky.enabled", true)) {
                log.info("Fog and sky looks are off (fog.enabled and sky.enabled are false); no data pack.");
                return;
            }
            var looks = FxConfig.looks(config.getConfigurationSection("fog"), log::warn);
            var events = config(data, "events.yml");
            boolean fog = config.getBoolean("fog.enabled", true);
            var timeline = new FxTimeline(looks, FxConfig.levels(config.getConfigurationSection("fog")),
                fog ? skyMist(events, "solar_eclipse") : null, fog ? skyMist(events, "aurora") : null,
                fog ? skyMist(events, "blood_moon") : null);
            write(pack, timeline);
            loaded = timeline.layout();
            context.getLifecycleManager().registerEventHandler(LifecycleEvents.DATAPACK_DISCOVERY, event -> {
                try {
                    event.registrar().discoverPack(pack, "fx", c -> c.title(Component.text("UCUCraft Weather fog and sky"))
                        .autoEnableOnServerStart(true));
                } catch (IOException e) {
                    throw new UncheckedIOException(e);
                }
            });
            log.info("Fog and sky data pack ready: " + looks.size() + " fog profiles, " + timeline.layout().slots() + " looks.");
        } catch (IOException | RuntimeException e) {
            loaded = null;
            log.error("Could not build the fog and sky data pack; fog falls back to nothing: " + e);
        }
    }

    private static FxTimeline.SkyMist skyMist(YamlConfiguration events, String event) {
        String path = "events." + event + ".fog.";
        // Give the upper arc room above the horizon without changing haze in ordinary weather.
        // Keep the black sun and the blood moon (64 blocks out) clear of the mist.
        double minEnd = event.equals("aurora")
            ? 2.8 * Math.clamp(events.getDouble("events.aurora.curtains.distance", 160), 30, 320) : 160;
        String profile = events.getString(path + "profile");
        if (profile == null) return null;
        return new FxTimeline.SkyMist(profile, Math.clamp(events.getDouble(path + "density"), 0, 1), minEnd);
    }

    /** Config from the data folder, with the bundled file for missing keys (or alone on first start). */
    private static YamlConfiguration config(Path data, String name) throws IOException {
        var config = new YamlConfiguration();
        YamlConfiguration bundled = null;
        try (InputStream in = WeatherBootstrap.class.getResourceAsStream("/" + name)) {
            if (in != null) config.setDefaults(bundled = YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8)));
        }
        Path file = data.resolve(name);
        // On the first start there is no file yet. Sections read from defaults alone come back empty, so use the bundled file.
        if (!Files.isRegularFile(file) && bundled != null) return bundled;
        if (Files.isRegularFile(file)) {
            try {
                config.load(file.toFile());
            } catch (org.bukkit.configuration.InvalidConfigurationException e) {
                throw new IOException(name + ": " + e.getMessage(), e);
            }
        }
        return config;
    }

    private static void write(Path pack, FxTimeline timeline) throws IOException {
        if (Files.isDirectory(pack)) try (Stream<Path> old = Files.walk(pack)) {
            for (Path p : old.sorted(Comparator.reverseOrder()).toList()) Files.delete(p);
        }
        for (var e : timeline.datapack("UCUCraft Weather: per-player fog and sky").entrySet()) {
            Path file = pack.resolve(e.getKey());
            Files.createDirectories(file.getParent());
            Files.writeString(file, e.getValue(), StandardCharsets.UTF_8);
        }
        Files.write(pack.resolve("README.txt"), List.of("Generated by UcucraftWeather at startup from config.yml (fog.profiles).",
            "Edits here are overwritten. Change config.yml and restart instead."), StandardCharsets.UTF_8);
    }
}
