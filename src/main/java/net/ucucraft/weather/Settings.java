package net.ucucraft.weather;

import java.util.*;
import java.util.logging.Logger;
import net.ucucraft.weather.fx.FxConfig;
import net.ucucraft.weather.fx.FxTimeline;
import net.ucucraft.weather.model.*;
import net.ucucraft.weather.model.Calendar;
import net.ucucraft.weather.util.Specs;
import net.ucucraft.weather.util.Specs.EffectSpec;
import net.ucucraft.weather.util.Specs.ParticleSpec;
import net.ucucraft.weather.util.Specs.SoundSpec;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;

/** Everything from config.yml, climate.yml and events.yml, parsed and validated once per load. */
public final class Settings {
    public record Performance(int playerInterval, int particleInterval, int atmosphereInterval, int spawnTries,
                              long growthCacheMillis, double viewDistance) {}

    public record HeatSources(boolean enabled, int radius, double warmth, Set<Material> blocks) {}

    public record Rain(double lightningPerMinute, boolean realLightning, double[] lightningDistance,
                       ParticleSpec snow, int snowCount, double snowSpread, Set<String> snowyBiomes, double snowCoverage,
                       boolean wetsMobs) {}

    public record WindFx(boolean particles, double particleMin, ParticleSpec particle, int count, double speed,
                         boolean leaves, ParticleSpec leaf, int leafCount, List<String> leafBiomes,
                         SoundSpec sound, double soundMin) {}

    /**
     * A fog profile: the real fog look (colour, distances, sky tint) and optional accent
     * particles (ash flakes, blowing sand); particle is null for fog alone.
     */
    public record FogProfile(String key, FxTimeline.FogLook look, ParticleSpec particle, int count, double spread, double height) {}

    public record BiomeFog(String profile, double density) {}

    public record Fog(boolean enabled, boolean sky, int levels, Map<String, FogProfile> profiles, Map<String, BiomeFog> biomes,
                      boolean shore, String shoreProfile, int shoreDistance, double shoreDensity, double shoreFloor,
                      double rainMist, String stormProfile, double biomeBlend, double fadeSeconds) {}

    public record WindSpeed(boolean enabled, double min, double tailwind, double headwind) {}

    /**
     * @param exposed   null when the rule applies indoors and out
     * @param feltBelow the rule needs a felt temperature at or below this; +infinity for any
     */
    public record Rule(Set<Conditions> when, Boolean exposed, double feltBelow, List<EffectSpec> effects, int freezeTicks, float exhaustion) {
        public boolean matches(Set<Conditions> conditions, boolean openSky, double felt) {
            return conditions.containsAll(when) && (exposed == null || exposed == openSky) && felt <= feltBelow;
        }
    }

    public record Effects(boolean enabled, WindSpeed windSpeed, List<Rule> rules) {}

    /**
     * curves: block → curve, or null for exempt blocks. Blocks not listed use the fallback only
     * if they are plants (crops, saplings, pumpkin and melon fruit), so amethyst, dripstone and
     * other non-plant growth is never thinned.
     */
    public record Growth(boolean enabled, GrowthCurve fallback, Map<Material, GrowthCurve> curves) {
        public GrowthCurve curve(Material type) {
            if (curves.containsKey(type)) return curves.get(type);
            return isPlant(type) ? fallback : null;
        }

        static boolean isPlant(Material type) {
            return org.bukkit.Tag.CROPS.isTagged(type) || org.bukkit.Tag.SAPLINGS.isTagged(type)
                || type == Material.PUMPKIN || type == Material.MELON || type == Material.ATTACHED_PUMPKIN_STEM
                || type == Material.ATTACHED_MELON_STEM;
        }
    }

    public final Set<String> worlds;
    public final Map<String, Atmosphere.Bounds> bounds;
    public final Belt fallbackBelt;
    public final boolean controlWorldWeather, announceSeasons;
    public final Performance performance;
    public final double timescale;
    public final Temperature.Settings temperature;
    public final HeatSources heatSources;
    public final Conditions.Thresholds thresholds;
    public final Rain rain;
    public final WindFx windFx;
    public final Fog fog;
    public final Effects effects;
    public final Growth growth;
    public final boolean dailyWeather, greenhouses, shoreIce;
    /** Blocks over which daily outlooks and region climate fade into their neighbours; 0 for hard edges. */
    public final double blendDistance;
    public final double particleDensity;
    public final int hudInterval;
    public final Climate climate;
    public final Calendar calendar;
    public final Atmosphere.WindSettings wind;
    public final List<SystemType> systemTypes;
    public final YamlConfiguration events;

    public Settings(FileConfiguration config, YamlConfiguration climateYml, YamlConfiguration eventsYml, Logger log) {
        dailyWeather = config.getBoolean("daily-weather", true);
        greenhouses = config.getBoolean("greenhouses", true);
        shoreIce = config.getBoolean("shore-ice", true);
        blendDistance = Math.clamp(config.getDouble("blend-distance", 96), 0, 512);
        particleDensity = Math.clamp(config.getDouble("particle-density", 1), 0, 3);
        worlds = Set.copyOf(config.getStringList("worlds"));
        var b = new HashMap<String, Atmosphere.Bounds>();
        ConfigurationSection bs = config.getConfigurationSection("bounds");
        if (bs != null) for (String key : bs.getKeys(false)) {
            ConfigurationSection c = bs.getConfigurationSection(key);
            if (c == null) continue;
            double x0 = c.getDouble("min-x", -5000), z0 = c.getDouble("min-z", -5000);
            double x1 = c.getDouble("max-x", 5000), z1 = c.getDouble("max-z", 5000);
            if (x1 - x0 < 64 || z1 - z0 < 64) log.warning("bounds." + key + " is too small; using ±5000");
            else b.put(key, new Atmosphere.Bounds(x0, z0, x1, z1));
        }
        b.putIfAbsent("default", new Atmosphere.Bounds(-5000, -5000, 5000, 5000));
        bounds = Map.copyOf(b);
        Belt fb = Belt.fromKey(config.getString("fallback-belt", "temperate"));
        if (fb == null) log.warning("fallback-belt: unknown belt; using temperate");
        fallbackBelt = fb == null ? Belt.TEMPERATE : fb;
        controlWorldWeather = config.getBoolean("control-world-weather", true);
        announceSeasons = config.getBoolean("announce-seasons", true);

        performance = new Performance(Math.max(1, config.getInt("performance.player-interval", 10)),
            Math.max(1, config.getInt("performance.particle-interval", 5)),
            Math.max(1, config.getInt("performance.atmosphere-interval", 20)),
            Math.max(1, config.getInt("performance.spawn-tries", 6)),
            Math.max(1, config.getLong("performance.growth-cache-seconds", 30)) * 1000,
            config.getDouble("performance.view-distance", 160));
        timescale = Math.max(0, config.getDouble("timescale", 1));

        temperature = new Temperature.Settings(config.getDouble("temperature.lapse-per-100-blocks", 6),
            config.getInt("temperature.sea-level", 64), config.getDouble("temperature.rain-cooling", 3),
            config.getDouble("temperature.storm-cooling", 2), config.getDouble("temperature.sun-warming", 3),
            config.getDouble("temperature.shelter-target", 16), Shapes.clamp01(config.getDouble("temperature.shelter-blend", 0.4)),
            config.getInt("temperature.underground-depth", 8), Shapes.clamp01(config.getDouble("temperature.underground-blend", 0.8)));
        var heatBlocks = EnumSet.noneOf(Material.class);
        for (String name : config.getStringList("temperature.heat-sources.blocks")) {
            Material m = Material.matchMaterial(name);
            if (m == null) log.warning("temperature.heat-sources: unknown block " + name);
            else heatBlocks.add(m);
        }
        heatSources = new HeatSources(config.getBoolean("temperature.heat-sources.enabled", true),
            Math.clamp(config.getInt("temperature.heat-sources.radius", 3), 1, 6),
            config.getDouble("temperature.heat-sources.warmth", 12), heatBlocks);

        thresholds = new Conditions.Thresholds(config.getDouble("conditions.rain", 0.25), config.getDouble("conditions.storm", 0.4),
            config.getDouble("conditions.fog", 0.45), config.getDouble("conditions.windy", 0.65),
            config.getDouble("conditions.blizzard-wind", 0.6), config.getDouble("conditions.snow-below", 0.5),
            config.getDouble("conditions.heat", 33), config.getDouble("conditions.cold", -8));

        ConfigurationSection snow = section(config, "rain.snow-particles");
        rain = new Rain(config.getDouble("rain.lightning-per-minute", 4), config.getBoolean("rain.real-lightning", false),
            Specs.range(config.get("rain.lightning-distance"), 80), Specs.particle(snow, "rain.snow-particles", log),
            snow.getInt("count", 40), snow.getDouble("spread", 10), Set.copyOf(config.getStringList("rain.snowy-biomes")),
            Shapes.clamp01(config.getDouble("rain.snow-coverage", 0.75)), config.getBoolean("rain.wets-mobs", true));

        ConfigurationSection wp = section(config, "wind.particles"), wl = section(config, "wind.leaves");
        windFx = new WindFx(wp.getBoolean("enabled", true), wp.getDouble("min-strength", 0.45),
            Specs.particle(wp, "wind.particles", log), wp.getInt("count", 6), wp.getDouble("speed", 0.35),
            wl.getBoolean("enabled", true), Specs.particle(wl, "wind.leaves", log), wl.getInt("count", 4),
            wl.getStringList("biomes"), Specs.sound(config, "wind.sound", log), config.getDouble("wind.sound.min-strength", 0.7));

        var profiles = new LinkedHashMap<String, FogProfile>();
        ConfigurationSection fogSection = config.getConfigurationSection("fog");
        for (FxTimeline.FogLook look : FxConfig.looks(fogSection, log::warning)) {
            ConfigurationSection pc = config.getConfigurationSection("fog.profiles." + look.key() + ".particle");
            String where = "fog.profiles." + look.key() + ".particle";
            profiles.put(look.key(), pc == null ? new FogProfile(look.key(), look, null, 0, 0, 0)
                : new FogProfile(look.key(), look, Specs.particle(pc, where, log), pc.getInt("count", 20), pc.getDouble("spread", 9),
                    pc.getDouble("height", 3)));
        }
        var biomeFog = new HashMap<String, BiomeFog>();
        ConfigurationSection bf = config.getConfigurationSection("fog.biomes");
        if (bf != null) for (String key : bf.getKeys(false)) {
            ConfigurationSection c = bf.getConfigurationSection(key);
            if (c == null) continue;
            String profile = c.getString("profile", "mist");
            if (!profiles.containsKey(profile)) log.warning("fog.biomes." + key + ": unknown profile " + profile);
            else biomeFog.put(key.contains(":") ? key : "minecraft:" + key, new BiomeFog(profile, Shapes.clamp01(c.getDouble("density", 0.5))));
        }
        String shoreProfile = config.getString("fog.shore.profile", "sea_mist");
        String stormProfile = config.getString("fog.storm-profile", "storm");
        if (!profiles.containsKey(shoreProfile)) log.warning("fog.shore.profile: unknown profile " + shoreProfile);
        if (!profiles.containsKey(stormProfile)) log.warning("fog.storm-profile: unknown profile " + stormProfile);
        if (!profiles.containsKey("mist")) log.warning("fog.profiles: a 'mist' profile is expected for rain and fog banks");
        fog = new Fog(config.getBoolean("fog.enabled", true), config.getBoolean("sky.enabled", true), FxConfig.levels(fogSection),
            Collections.unmodifiableMap(profiles), Map.copyOf(biomeFog),
            config.getBoolean("fog.shore.enabled", true), shoreProfile, Math.clamp(config.getInt("fog.shore.distance", 320), 32, 512),
            Shapes.clamp01(config.getDouble("fog.shore.density", 0.55)), Shapes.clamp01(config.getDouble("fog.shore.floor", 0.3)),
            config.getDouble("fog.rain-mist", 0.35), stormProfile, Math.clamp(config.getDouble("fog.biome-blend", 24), 0, 64),
            Math.clamp(config.getDouble("fog.fade-seconds", 8), 0, 60));

        var rules = new ArrayList<Rule>();
        int i = 0;
        for (Map<?, ?> m : config.getMapList("effects.rules")) {
            i++;
            String where = "effects.rules #" + i;
            var when = EnumSet.noneOf(Conditions.class);
            if (m.get("when") instanceof List<?> l) for (Object o : l) {
                try {
                    when.add(Conditions.valueOf(String.valueOf(o).toUpperCase(Locale.ROOT)));
                } catch (IllegalArgumentException e) {
                    log.warning(where + ": unknown condition " + o);
                }
            }
            if (when.isEmpty()) {
                log.warning(where + ": needs at least one condition in when");
                continue;
            }
            Boolean exposed = m.get("exposed") instanceof Boolean x ? x : null;
            @SuppressWarnings("unchecked")
            List<Map<?, ?>> fx = m.get("effects") instanceof List<?> l ? (List<Map<?, ?>>) (List<?>) l.stream()
                .filter(Map.class::isInstance).toList() : List.of();
            rules.add(new Rule(when, exposed,
                m.get("felt-below") instanceof Number n ? n.doubleValue() : Double.POSITIVE_INFINITY, Specs.effects(fx, where, log),
                m.get("freeze-ticks") instanceof Number n ? n.intValue() : 0,
                m.get("exhaustion") instanceof Number n ? n.floatValue() : 0));
        }
        effects = new Effects(config.getBoolean("effects.enabled", true),
            new WindSpeed(config.getBoolean("effects.wind-speed.enabled", true), config.getDouble("effects.wind-speed.min-strength", 0.45),
                config.getDouble("effects.wind-speed.tailwind", 0.12), config.getDouble("effects.wind-speed.headwind", -0.08)),
            List.copyOf(rules));

        var curves = new EnumMap<Material, GrowthCurve>(Material.class);
        ConfigurationSection groups = config.getConfigurationSection("growth.groups");
        if (groups != null) for (String key : groups.getKeys(false)) {
            ConfigurationSection g = groups.getConfigurationSection(key);
            if (g == null) continue;
            GrowthCurve curve = "none".equalsIgnoreCase(g.getString("curve")) ? null : curve(g.getConfigurationSection("curve"));
            for (String name : g.getStringList("blocks")) {
                Material m = Material.matchMaterial(name);
                if (m == null || !m.isBlock()) log.warning("growth.groups." + key + ": unknown block " + name);
                else curves.put(m, curve);
            }
        }
        growth = new Growth(config.getBoolean("growth.enabled", true), curve(config.getConfigurationSection("growth.default")), curves);
        hudInterval = Math.max(2, config.getInt("debug.hud-interval", 10));

        // climate.yml
        var seasons = new ArrayList<Season>();
        for (Map<?, ?> m : climateYml.getMapList("seasons")) {
            String key = String.valueOf(m.get("key"));
            seasons.add(new Season(key, m.get("name") != null ? String.valueOf(m.get("name")) : key,
                m.get("days") instanceof Number n ? Math.max(1, n.intValue()) : 8, doubles(m.get("systems")),
                doubles(m.get("events")), m.get("fog") instanceof Number n ? n.doubleValue() : 1));
        }
        if (seasons.isEmpty()) {
            log.warning("climate.yml has no seasons; using one 8-day season");
            seasons.add(new Season("year", "Year", 8, Map.of(), Map.of(), 1));
        }
        calendar = new Calendar(seasons);

        var belts = new EnumMap<Belt, Climate.BeltClimate>(Belt.class);
        ConfigurationSection bc = climateYml.getConfigurationSection("belts");
        if (bc != null) for (String key : bc.getKeys(false)) {
            Belt belt = Belt.fromKey(key);
            ConfigurationSection c = bc.getConfigurationSection(key);
            if (belt == null || c == null) {
                log.warning("climate.yml belts: unknown belt " + key);
                continue;
            }
            belts.put(belt, new Climate.BeltClimate(c.getDouble("mean", 10), c.getDouble("seasonal", 8), c.getDouble("daily", 5),
                c.getDouble("wetness", 1), c.getDouble("storminess", 1), c.getDouble("fog", 1), c.getDouble("wind-from", 270),
                c.getDouble("wind", 0.5), Shapes.clamp01(c.getDouble("monsoon", 0))));
        }
        var regions = new HashMap<String, Climate.RegionClimate>();
        ConfigurationSection rc = climateYml.getConfigurationSection("regions");
        if (rc != null) for (String key : rc.getKeys(false)) {
            ConfigurationSection c = rc.getConfigurationSection(key);
            if (c != null) regions.put(key.toLowerCase(Locale.ROOT), new Climate.RegionClimate(c.getDouble("temperature", 0),
                c.getDouble("wetness", 1), c.getDouble("storminess", 1), c.getDouble("fog", 1), c.getDouble("daily", 1), c.getDouble("wind", 1)));
        }
        climate = new Climate(belts, regions);
        wind = new Atmosphere.WindSettings(climateYml.getDouble("wind.swing-degrees", 25),
            Specs.duration(climateYml, "wind.period", 90 * 60_000L) / 60_000.0,
            Shapes.clamp01(climateYml.getDouble("wind.gustiness", 0.25)), climateYml.getDouble("wind.blocks-per-second", 3));

        var types = new ArrayList<SystemType>();
        ConfigurationSection sys = climateYml.getConfigurationSection("systems");
        if (sys != null) for (String key : sys.getKeys(false)) {
            ConfigurationSection c = sys.getConfigurationSection(key);
            if (c == null) continue;
            var typeBelts = EnumSet.noneOf(Belt.class);
            for (String name : c.getStringList("belts")) {
                Belt belt = Belt.fromKey(name);
                if (belt == null) log.warning("systems." + key + ": unknown belt " + name);
                else typeBelts.add(belt);
            }
            String climateKey = c.getString("climate", "wetness");
            if (!Set.of("wetness", "storminess", "fog").contains(climateKey)) {
                log.warning("systems." + key + ".climate must be wetness, storminess or fog");
                climateKey = "wetness";
            }
            double[] radius = Specs.range(c.get("radius"), 300);
            radius[0] = Math.max(16, radius[0]);
            radius[1] = Math.max(radius[0], radius[1]);
            types.add(new SystemType(key, radius, Specs.range(c.get("intensity"), 0.8), Specs.range(c.get("life"), 15),
                c.getDouble("precipitation", 0), c.getDouble("storm", 0), c.getDouble("fog", 0), c.getDouble("wind", 0),
                c.getDouble("spin", 0), c.getDouble("speed", 1), c.getDouble("poleward", 0), Math.max(0, c.getInt("max", 1)),
                Shapes.clamp01(c.getDouble("chance", 0.5)), climateKey, Collections.unmodifiableSet(typeBelts),
                c.getBoolean("over-sea", false), c.getBoolean("cyclone", false)));
        }
        systemTypes = List.copyOf(types);
        events = eventsYml;
    }

    private static ConfigurationSection section(ConfigurationSection c, String path) {
        ConfigurationSection s = c.getConfigurationSection(path);
        return s != null ? s : new YamlConfiguration();
    }

    private static GrowthCurve curve(ConfigurationSection c) {
        if (c == null) return new GrowthCurve(3, 12, 28, 40);
        double[] opt = Specs.range(c.get("optimum"), 20);
        double min = Math.min(c.getDouble("min", 3), opt[0]), max = Math.max(c.getDouble("max", 40), opt[1]);
        return new GrowthCurve(min, opt[0], opt[1], max);
    }

    private static Map<String, Double> doubles(Object value) {
        var out = new HashMap<String, Double>();
        if (value instanceof Map<?, ?> m)
            for (var e : m.entrySet()) if (e.getValue() instanceof Number n) out.put(String.valueOf(e.getKey()), n.doubleValue());
        return Map.copyOf(out);
    }

    public Atmosphere.Bounds bounds(String world) {
        return bounds.getOrDefault(world, bounds.get("default"));
    }
}
