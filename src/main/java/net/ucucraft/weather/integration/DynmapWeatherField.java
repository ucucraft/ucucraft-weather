package net.ucucraft.weather.integration;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.regex.Pattern;
import net.ucucraft.weather.WeatherPlugin;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.model.FieldGrid;
import net.ucucraft.weather.util.Json;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.plugin.Plugin;

/**
 * Publishes each world's wind and weather fog as a grid for the Windy-style web map layer
 * ({@code ucucraftweather.js}). The grid is sampled on the main thread within a few
 * milliseconds per tick, then written off-thread into Dynmap's web folder as
 * {@code ucucraft/weather_<world>.json}. The script is installed into {@code js/}; Dynmap
 * loads it once {@code type: ucucraftweather} is listed under components in its configuration.
 */
public final class DynmapWeatherField implements Runnable {
    public static final String COMPONENT = "ucucraftweather";
    /** Server look for the whole map page: title badge, frosted panels, seasonal snowfall. */
    public static final String THEME = "ucucrafttheme";
    private static final long BUDGET_NANOS = 3_000_000;

    private final WeatherPlugin plugin;
    private final WeatherService service;
    private final Path web;
    private final double spacing;
    private final long refreshMillis;
    private final int smoothing;
    private final Map<String, double[]> coasts = new HashMap<>();
    /** Recent cyclone positions by world and system, one point per refresh. */
    private final Map<String, ArrayDeque<double[]>> tracks = new HashMap<>();
    private static final int TRACK_POINTS = 48;
    private final WorldEventsBridge bridge;

    private Build build;
    private final Deque<String> queue = new ArrayDeque<>();
    private long nextRound;
    private boolean failed;

    private static final class Build {
        final WorldWeather weather;
        final FieldGrid grid;
        final double[] coast;
        final List<String> kinds;
        int next;

        Build(WorldWeather weather, FieldGrid grid, double[] coast, List<String> kinds) {
            this.weather = weather;
            this.grid = grid;
            this.coast = coast;
            this.kinds = kinds;
        }
    }

    private DynmapWeatherField(WeatherPlugin plugin, Path web) {
        this.plugin = plugin;
        this.service = plugin.service();
        this.web = web;
        this.bridge = new WorldEventsBridge(plugin);
        var config = plugin.getConfig();
        spacing = Math.clamp(config.getDouble("dynmap.field.spacing", 80), 16, 1024);
        refreshMillis = 1000L * Math.clamp(config.getInt("dynmap.field.refresh-seconds", 15), 5, 600);
        smoothing = Math.clamp(config.getInt("dynmap.field.smoothing", 3), 0, 8);
    }

    /** Sets up the layer, or returns null (with a log line) when Dynmap's web folder is unknown. */
    public static DynmapWeatherField create(WeatherPlugin plugin, Plugin dynmap) {
        Path web = webFolder(plugin, dynmap);
        if (web == null || !Files.isDirectory(web)) {
            plugin.getLogger().warning("Dynmap web folder not found" + (web == null ? "" : " at " + web)
                + "; set dynmap.web-dir in config.yml for the wind and fog map layers.");
            return null;
        }
        var field = new DynmapWeatherField(plugin, web);
        field.installScript(dynmap);
        return field;
    }

    private static Path webFolder(WeatherPlugin plugin, Plugin dynmap) {
        String configured = plugin.getConfig().getString("dynmap.web-dir", "");
        if (configured != null && !configured.isBlank()) return Path.of(configured);
        Path data = dynmap.getDataFolder().toPath();
        String webpath = "web";
        try {
            var m = Pattern.compile("(?m)^webpath:\\s*\"?([^\"\\s#]+)").matcher(Files.readString(data.resolve("configuration.txt")));
            if (m.find()) webpath = m.group(1);
        } catch (IOException ignored) {
            // Dynmap writes its configuration on first start; the default applies until then.
        }
        Path p = Path.of(webpath);
        return p.isAbsolute() ? p : data.resolve(p);
    }

    private void installScript(Plugin dynmap) {
        for (String component : List.of(COMPONENT, THEME)) {
            try (InputStream in = plugin.getResource("dynmap/" + component + ".js")) {
                if (in == null) throw new IOException("script missing from the plugin jar");
                byte[] script = in.readAllBytes();
                Path target = web.resolve("js").resolve(component + ".js");
                if (!Files.exists(target) || !Arrays.equals(Files.readAllBytes(target), script)) {
                    Files.createDirectories(target.getParent());
                    Files.write(target, script);
                }
            } catch (IOException ex) {
                plugin.getLogger().warning("Could not install the Dynmap script " + component + ".js: " + ex);
            }
        }
        try {
            Files.createDirectories(web.resolve("ucucraft"));
            String config = Files.readString(dynmap.getDataFolder().toPath().resolve("configuration.txt"));
            if (!listed(config, COMPONENT))
                plugin.getLogger().info("Wind and fog map layers: add '- class: org.dynmap.ClientComponent' with 'type: "
                    + COMPONENT + "' under components in plugins/dynmap/configuration.txt, then run /dynmap reload.");
            if (!listed(config, THEME))
                plugin.getLogger().info("UCUCraft map theme (optional): add a ClientComponent with 'type: " + THEME + "' the same way.");
        } catch (IOException ignored) {
            // Checked again on the next reload.
        }
    }

    private static boolean listed(String config, String component) {
        return Pattern.compile("(?m)^\\s*-?\\s*type:\\s*\"?" + component + "\\b").matcher(config).find();
    }

    /** File name of a world's data, matched by the script. */
    public static String fileName(String world) {
        return "weather_" + world.replaceAll("[^A-Za-z0-9_.-]", "_") + ".json";
    }

    /** Fog profile keys in index order; index 0 means no fog. */
    private List<String> kinds() {
        var out = new ArrayList<String>();
        out.add("none");
        out.addAll(service.settings().fog.profiles().keySet());
        return out;
    }

    private List<String[]> palette(List<String> kinds) {
        var out = new ArrayList<String[]>();
        for (String key : kinds) {
            var profile = service.settings().fog.profiles().get(key);
            int rgb = profile == null ? 0xC4CDD5 : profile.look().fog();
            out.add(new String[]{key, String.format(Locale.ROOT, "#%06X", rgb & 0xFFFFFF)});
        }
        return out;
    }

    @Override public void run() {
        if (failed) return;
        try {
            long deadline = System.nanoTime() + BUDGET_NANOS;
            if (build == null) {
                if (queue.isEmpty()) {
                    long now = System.currentTimeMillis();
                    if (now < nextRound) return;
                    nextRound = now + refreshMillis;
                    for (var w : service.worlds()) queue.add(w.world.getName());
                }
                while (build == null && !queue.isEmpty()) build = begin(queue.poll());
                if (build == null) return;
            }
            var grid = build.grid;
            while (build.next < grid.size() && System.nanoTime() < deadline) {
                int index = build.next++;
                int i = index % grid.nx, k = index / grid.nx;
                int x = (int) Math.floor(grid.cellX(i)), z = (int) Math.floor(grid.cellZ(k));
                if (Double.isNaN(build.coast[index])) build.coast[index] = service.mapCoast(build.weather.world, x, z);
                grid.set(index, service.mapCell(build.weather, x, z, build.coast[index], build.kinds));
            }
            if (build.next >= grid.size()) finish(build);
        } catch (RuntimeException ex) {
            failed = true;
            build = null;
            plugin.getLogger().warning("Wind and fog map layer stopped until reload: " + ex);
        }
    }

    private Build begin(String world) {
        WorldWeather w = null;
        for (var candidate : service.worlds()) if (candidate.world.getName().equals(world)) w = candidate;
        if (w == null) return null;
        var grid = new FieldGrid(service.settings().bounds(world), spacing);
        String key = world + "|" + grid.x0 + "|" + grid.z0 + "|" + grid.step + "|" + grid.nx + "|" + grid.nz;
        double[] coast = coasts.computeIfAbsent(key, k -> {
            double[] fresh = new double[grid.size()];
            Arrays.fill(fresh, Double.NaN);
            return fresh;
        });
        return new Build(w, grid, coast, kinds());
    }

    private void finish(Build done) {
        build = null;
        done.grid.smooth(smoothing);
        String world = done.weather.world.getName();
        String json = done.grid.toJson(world, System.currentTimeMillis(), service.settings().thresholds.windy(),
            palette(done.kinds), extras(done));
        Path target = web.resolve("ucucraft").resolve(fileName(world));
        plugin.getServer().getScheduler().runTaskAsynchronously(plugin, () -> write(target, json));
    }

    /** Cyclones with their recent track, events with what their animation needs, and timing. */
    private String extras(Build done) {
        var w = done.weather;
        var grid = done.grid;
        String world = w.world.getName();
        var out = new StringBuilder();
        out.append(",\"fogThreshold\":").append(Json.write(service.settings().thresholds.fog()));
        out.append(",\"season\":").append(Json.write(w.date(service.settings().calendar).season().displayName()));
        out.append(",\"timescale\":").append(Json.write(service.timescale()));

        var cyclones = new ArrayList<Map<String, Object>>();
        var alive = new HashSet<String>();
        for (var system : w.atmosphere.systems()) {
            if (!system.type.cyclone()) continue;
            String id = world + "#" + system.id;
            alive.add(id);
            var track = tracks.computeIfAbsent(id, k -> new ArrayDeque<>());
            double[] last = track.peekLast();
            if (last == null || Math.hypot(last[0] - system.x, last[1] - system.z) >= 4) {
                track.addLast(new double[]{system.x, system.z});
                while (track.size() > TRACK_POINTS) track.removeFirst();
            }
            var c = new LinkedHashMap<String, Object>();
            c.put("id", system.id);
            c.put("x", system.x);
            c.put("z", system.z);
            c.put("r", system.radius);
            c.put("strength", system.strength());
            c.put("spin", Math.signum(system.type.spin()));
            c.put("vx", system.velocity.x());
            c.put("vz", system.velocity.z());
            c.put("age", system.age);
            c.put("life", system.lifeSeconds);
            var points = new ArrayList<double[]>(track);
            c.put("track", points);
            cyclones.add(c);
        }
        tracks.keySet().removeIf(id -> id.startsWith(world + "#") && !alive.contains(id));
        out.append(",\"cyclones\":").append(Json.write(cyclones));

        var events = new ArrayList<Map<String, Object>>();
        for (var e : service.events().active(w.world)) {
            var m = new LinkedHashMap<String, Object>();
            m.put("key", e.key());
            if (e.center != null) {
                m.put("x", e.center.getX());
                m.put("z", e.center.getZ());
                m.put("r", e.radius);
            } else {
                m.put("bands", coverage(w, grid, e));
            }
            m.put("age", e.age() / 20.0);
            m.put("duration", e.durationTicks / 20.0);
            m.put("strength", e.mapStrength());
            e.mapInfo(m);
            events.add(m);
        }
        for (var running : bridge.running()) {
            // Without bounds (older UcucraftWorldEvents) the event is server-wide: a label in the hover readout only.
            if (running.low() != null && running.low().getWorld() != w.world) continue;
            var m = new LinkedHashMap<String, Object>();
            m.put("key", "worldevent:" + running.id());
            m.put("label", running.label());
            if (running.low() != null)
                m.put("box", new double[]{running.low().getX(), running.low().getZ(), running.high().getX(), running.high().getZ()});
            m.put("strength", 1.0);
            events.add(m);
        }
        out.append(",\"events\":").append(Json.write(events));
        return out.toString();
    }

    /** Z ranges a world-wide event covers, sampled down the middle of the map (belts run east to west). */
    private List<double[]> coverage(WorldWeather w, FieldGrid grid, net.ucucraft.weather.event.ActiveEvent e) {
        var bands = new ArrayList<double[]>();
        double x = grid.cellX(grid.nx / 2);
        double start = Double.NaN;
        for (int k = 0; k < grid.nz; k++) {
            double z = grid.cellZ(k);
            boolean in = e.covers(new org.bukkit.Location(w.world, x, w.world.getSeaLevel() + 1, z));
            if (in && Double.isNaN(start)) start = z - grid.step / 2;
            if (!in && !Double.isNaN(start)) {
                bands.add(new double[]{start, z - grid.step / 2});
                start = Double.NaN;
            }
        }
        if (!Double.isNaN(start)) bands.add(new double[]{start, grid.z0 + grid.nz * grid.step});
        return bands;
    }

    private void write(Path target, String json) {
        try {
            Files.createDirectories(target.getParent());
            Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            plugin.getLogger().warning("Could not write the wind and fog map data: " + ex);
        }
    }
}
