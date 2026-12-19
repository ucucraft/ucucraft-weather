package net.ucucraft.weather;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import net.ucucraft.weather.api.SeasonChangeEvent;
import net.ucucraft.weather.event.EventManager;
import net.ucucraft.weather.model.*;
import net.ucucraft.weather.model.Calendar;
import net.ucucraft.weather.world.*;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Owns the weather of every configured world and computes the weather at any point. */
public final class WeatherService {
    private final Logger log;
    private final DataStore data;
    private final DisasterFluids fluids = new DisasterFluids();

    public DisasterFluids fluids() {
        return fluids;
    }
    private Settings settings;
    private ClimateSource climate;
    private final Temperature temperature;
    private final EventManager events;
    private final Map<String, WorldWeather> worlds = new LinkedHashMap<>();
    private double timescale;
    private net.ucucraft.weather.fx.Fx fx;
    private net.ucucraft.weather.fx.SeasonClock seasonClock;

    public WeatherService(Settings settings, ClimateSource climate, DataStore data, Logger log) {
        this.settings = settings;
        this.climate = climate;
        this.data = data;
        this.log = log;
        this.temperature = new Temperature(settings.temperature, settings.climate);
        this.events = new EventManager(this, log);
        this.timescale = settings.timescale;
        events.configure(settings.events);
    }

    /** Applies reloaded settings; keeps live systems whose type still exists. */
    public void reload(Settings settings) {
        this.settings = settings;
        this.timescale = settings.timescale;
        temperature.configure(settings.temperature, settings.climate);
        climate.fallback(settings.fallbackBelt);
        events.stopAll();
        events.configure(settings.events);
        for (WorldWeather w : worlds.values()) {
            w.landmasses = climate.landmasses(w.world, settings.bounds(w.world.getName()));
            w.atmosphere.configure(settings.climate, settings.systemTypes, settings.wind, settings.bounds(w.world.getName()),
                settings.performance.spawnTries());
            w.atmosphere.blend(settings.blendDistance);
            w.atmosphere.systems().removeIf(s -> w.atmosphere.type(s.type.key()) == null);
        }
        worlds.keySet().removeIf(name -> !settings.worlds.contains(name));
        loadWorlds();
    }

    /** Adds configured worlds that are loaded and not yet tracked; warms their sky. */
    public void loadWorlds() {
        for (String name : settings.worlds) {
            if (worlds.containsKey(name)) continue;
            World world = Bukkit.getWorld(name);
            if (world == null) continue;
            if (world.getEnvironment() != World.Environment.NORMAL) {
                log.warning(name + " is not an overworld; weather is only simulated in overworlds");
                continue;
            }
            var atmosphere = new Atmosphere(climate.probe(world), settings.climate, settings.systemTypes, settings.wind,
                settings.bounds(name), settings.performance.spawnTries());
            atmosphere.blend(settings.blendDistance);
            var w = new WorldWeather(world, atmosphere, data.dayOffset(name));
            Calendar.Date date = w.date(settings.calendar);
            w.landmasses = climate.landmasses(world, settings.bounds(name));
            w.seasonIndex = date.seasonIndex();
            int n = atmosphere.spawn(date.season(), settings.calendar.seasonalSwing(date.yearFraction()), ThreadLocalRandom.current(), true);
            worlds.put(name, w);
            log.info("Weather running in " + name + ": " + date.season().displayName() + ", day " + date.day() + ", " + n + " systems");
        }
    }

    /** The client visual layer, or null in tests. */
    public net.ucucraft.weather.fx.Fx fx() {
        return fx;
    }

    /** The data pack's season clock, which the pack's shaders follow; null when it is not loaded. */
    public void seasonClock(net.ucucraft.weather.fx.SeasonClock clock) {
        this.seasonClock = clock;
    }

    public void fx(net.ucucraft.weather.fx.Fx fx) {
        this.fx = fx;
    }

    public Settings settings() {
        return settings;
    }

    public ClimateSource climate() {
        return climate;
    }

    public DataStore data() {
        return data;
    }

    public EventManager events() {
        return events;
    }

    public Collection<WorldWeather> worlds() {
        return worlds.values();
    }

    public void unload(World world) {
        events.stop(world, null);
        worlds.remove(world.getName());
    }

    public WorldWeather of(World world) {
        return world == null ? null : worlds.get(world.getName());
    }

    public double timescale() {
        return timescale;
    }

    public void timescale(double value) {
        timescale = Math.max(0, value);
    }

    /** Atmosphere tick: moves and spawns systems, tracks the season, keeps global weather clear. */
    public void tickAtmosphere() {
        double dt = settings.performance.atmosphereInterval() / 20.0 * timescale;
        for (WorldWeather w : worlds.values()) {
            w.seconds += dt;
            Calendar.Date date = w.date(settings.calendar);
            w.atmosphere.step(dt, w.seconds);
            if (dt > 0) w.atmosphere.spawn(date.season(), settings.calendar.seasonalSwing(date.yearFraction()),
                ThreadLocalRandom.current(), false);
            checkSeason(w, date);
            // Grass and leaf colours are the same for everyone: the first weather world's season.
            if (seasonClock != null && w == worlds.values().iterator().next()) {
                boolean colours = fx != null && fx.pack().seasonColours();
                seasonClock.set(w.world, colours ? net.ucucraft.weather.fx.SeasonClock.code(settings.calendar, date, fx.pack().seasonFadeDays())
                    : net.ucucraft.weather.fx.FxTimeline.SEASON_NONE);
            }
            if (settings.controlWorldWeather && (w.world.hasStorm() || w.world.isThundering())) {
                w.world.setStorm(false);
                w.world.setThundering(false);
                w.world.setClearWeatherDuration(Integer.MAX_VALUE / 2);
            }
        }
        data.saveIfDirty();
    }

    void checkSeason(WorldWeather w, Calendar.Date date) {
        if (w.seasonIndex == date.seasonIndex()) return;
        String from = w.seasonIndex < 0 ? date.season().key() : settings.calendar.seasons().get(w.seasonIndex).key();
        w.seasonIndex = date.seasonIndex();
        Bukkit.getPluginManager().callEvent(new SeasonChangeEvent(w.world, from, date.season().key()));
        if (settings.announceSeasons) announceSeason(w, date);
    }

    /** A title across the screen and a chat line, for everyone in the world. */
    private void announceSeason(WorldWeather w, Calendar.Date date) {
        var lang = Lang.get();
        String key = date.season().key();
        String name = lang.season(date.season());
        String days = String.valueOf(date.season().days());
        var title = net.kyori.adventure.title.Title.title(
            lang.plain(lang.has("season.title." + key) ? "season.title." + key : "season.title.default", "season", name),
            lang.plain(lang.has("season.subtitle." + key) ? "season.subtitle." + key : "season.subtitle.default", "season", name, "days", days),
            net.kyori.adventure.title.Title.Times.times(java.time.Duration.ofMillis(800), java.time.Duration.ofSeconds(4),
                java.time.Duration.ofMillis(1200)));
        for (var p : w.world.getPlayers()) {
            p.showTitle(title);
            lang.send(p, "season.chat", "season", name, "days", days);
        }
    }

    /** Moves the calendar so today is the given day of the given season. */
    public void setSeason(WorldWeather w, int seasonIndex, int dayOfSeason) {
        Calendar cal = settings.calendar;
        int target = cal.seasonStart(seasonIndex) + Math.clamp(dayOfSeason, 0, cal.seasons().get(seasonIndex).days() - 1);
        Calendar.Date now = w.date(cal);
        long shift = target - now.dayOfYear();
        w.dayOffset += shift;
        data.dayOffset(w.world.getName(), w.dayOffset);
        checkSeason(w, w.date(cal));
    }

    public void skipDays(WorldWeather w, long days) {
        w.dayOffset += days;
        data.dayOffset(w.world.getName(), w.dayOffset);
        checkSeason(w, w.date(settings.calendar));
    }

    /** The weather at a point. {@code felt} adds nearby fire when cold (players only). */
    public Snapshot snapshot(WorldWeather w, Location loc, boolean felt) {
        return snapshot(w, loc, felt, false);
    }

    /** Map cells represent open air, even where no terrain chunk is loaded. */
    public Snapshot surfaceSnapshot(WorldWeather w, Location loc) {
        return snapshot(w, loc, false, true);
    }

    private Snapshot snapshot(WorldWeather w, Location loc, boolean felt, boolean surface) {
        World world = w.world;
        int x = loc.getBlockX(), y = loc.getBlockY(), z = loc.getBlockZ();
        ClimateSource.Local local = climate.at(world, x, y, z);
        Calendar.Date date = w.date(settings.calendar);
        Sky sky = sky(w, x, z, local, date, loc);
        Atmosphere.Sample sample = sky.sample();
        DailyWeather outlook = sky.outlook().main();
        boolean aurora = sky.aurora();
        boolean snowyBiome = world.isChunkLoaded(x >> 4, z >> 4)
            && settings.rain.snowyBiomes().contains(world.getBiome(x, y, z).getKey().toString());
        if (!aurora && snowyBiome) {
            double snow = Snowfall.intensity(world.getGameTime(), world.getSeed(), x, z, settings.rain.snowCoverage());
            sample = new Atmosphere.Sample(Math.max(sample.precipitation(), snow), sample.storm(), sample.fog(),
                Math.max(sample.cloud(), snow), sample.wind());
        }
        boolean exposed = surface || world.isChunkLoaded(x >> 4, z >> 4) && y >= world.getHighestBlockYAt(x, z);
        var in = new Temperature.Input(local.belt(), local.region(), y, local.surfaceY(), exposed, date.timeOfDay(),
            settings.calendar.seasonalSwing(date.yearFraction()), sample, events.temperature(world, x, z));
        Temperature.Breakdown t = temperature.compute(in, sky.outlook().degrees());
        double heat = felt && t.total() < settings.thresholds.cold() + 10 ? heatSource(loc) : 0;
        Set<Conditions> conditions = Conditions.of(sample, t.total() + heat, date.timeOfDay(), settings.thresholds, snowyBiome);
        if (outlook == DailyWeather.SLIPPERY || (conditions.contains(Conditions.RAIN)
                && (date.season().key().equals("spring") || t.total() < 3))
                || (conditions.contains(Conditions.SNOW) && date.season().key().equals("winter")))
            conditions.add(Conditions.SLIPPERY);
        return new Snapshot(local, sample, t, conditions, date, exposed, heat, aurora, outlook);
    }

    /** The open-sky weather over a column: moving systems, the day's outlook, auroras and event winds. */
    public record Sky(Atmosphere.Sample sample, DailyWeather.Mix outlook, boolean aurora) {}

    /**
     * The weather over a column, the same for every observer and wherever players are. Never loads
     * chunks. Snowy-biome flurries and everything below the sky are added per location by callers.
     */
    public Sky sky(WorldWeather w, int x, int z, ClimateSource.Local local, Calendar.Date date, Location at) {
        World world = w.world;
        Atmosphere.Sample sample = w.atmosphere.sample(x, z, w.seconds);
        DailyWeather.Mix outlook = settings.dailyWeather ? outlook(w, x, z, local, date) : DailyWeather.Mix.of(DailyWeather.FAIR);
        sample = outlook.apply(sample, w.atmosphere.windOverride() != null);
        boolean aurora = events.auroraAt(at);
        // An aurora clears the weather systems as well as the extra snowy-biome showers.
        if (aurora) sample = new Atmosphere.Sample(0, 0, 0, 0, sample.wind());
        Vec eventWind = events.wind(world, x, z);
        if (eventWind != null) sample = new Atmosphere.Sample(sample.precipitation(), sample.storm(), sample.fog(),
            sample.cloud(), sample.wind().plus(eventWind));
        return new Sky(sample, outlook, aurora);
    }

    private record Area(String region, String key) {}

    /**
     * Today's outlook at a column, blended with neighbouring areas' within the blend distance, so
     * a rainy region's rain thins out and a misty one's fog thickens across the border.
     */
    private DailyWeather.Mix outlook(WorldWeather w, int x, int z, ClimateSource.Local local, Calendar.Date date) {
        long seed = w.world.getSeed(), day = date.day();
        String season = date.season().key();
        DailyWeather main = DailyWeather.forecast(seed, day, DailyWeather.region(local.region(), x, z), season,
            settings.climate.region(local.region()).wetness());
        var probe = w.atmosphere.probe();
        var areas = Blend.shares(x, z, w.atmosphere.blend(), (px, pz) -> {
            String region = probe.region(px, pz);
            return new Area(region, DailyWeather.region(region, (int) Math.floor(px), (int) Math.floor(pz)));
        });
        if (areas.size() <= 1) return DailyWeather.Mix.of(main);
        var shares = new EnumMap<DailyWeather, Double>(DailyWeather.class);
        areas.forEach((area, share) -> shares.merge(DailyWeather.forecast(seed, day, area.key(), season,
            settings.climate.region(area.region()).wetness()), share, Double::sum));
        return DailyWeather.Mix.of(main, shares);
    }

    /**
     * One web-map cell: the open-sky wind and weather fog at a column. coast is the distance to the
     * mapped coastline (−1 unknown); callers cache it because the coast never moves.
     */
    public net.ucucraft.weather.model.FieldGrid.Cell mapCell(WorldWeather w, int x, int z, double coast,
                                                             List<String> kinds) {
        World world = w.world;
        ClimateSource.Local local = climate.at(world, x, world.getSeaLevel(), z);
        int y = local.mapped() ? Math.max(world.getSeaLevel(), local.surfaceY() + 1) : world.getSeaLevel() + 1;
        Location at = new Location(world, x + 0.5, Math.clamp(y, world.getMinHeight(), world.getMaxHeight() - 1), z + 0.5);
        Calendar.Date date = w.date(settings.calendar);
        Sky sky = sky(w, x, z, local, date, at);
        FogChoice event = events.fog(at);
        FogChoice fog = sky.aurora() ? (event == null ? FogChoice.NONE : event)
            : settings.fog.enabled() ? weatherFog(date, local, sky.sample(), coast, false, event) : FogChoice.NONE;
        int kind = fog.profile() == null ? 0 : Math.max(0, kinds.indexOf(fog.profile()));
        Vec wind = sky.sample().wind();
        return new net.ucucraft.weather.model.FieldGrid.Cell(wind.x(), wind.z(), fog.density(), kind);
    }

    /** Distance to the mapped coast from a column for map fog, or −1 without the map. */
    public double mapCoast(World world, int x, int z) {
        ClimateSource.Local local = climate.at(world, x, world.getSeaLevel(), z);
        if (!local.mapped()) return -1;
        Double d = climate.coastDistance(world, x, z, local.openSea() ? settings.fog.shoreDistance() : 80);
        return d == null ? -1 : d;
    }

    /** Temperature for growth at a block, without player-only terms. */
    public double temperature(WorldWeather w, Block block) {
        return snapshot(w, block.getLocation(), false).temperature().total();
    }

    private double heatSource(Location loc) {
        Settings.HeatSources h = settings.heatSources;
        if (!h.enabled() || h.blocks().isEmpty()) return 0;
        Block centre = loc.getBlock();
        int r = h.radius();
        for (int dx = -r; dx <= r; dx++)
            for (int dy = -1; dy <= 2; dy++)
                for (int dz = -r; dz <= r; dz++) {
                    if (!loc.getWorld().isChunkLoaded((centre.getX() + dx) >> 4, (centre.getZ() + dz) >> 4)) continue;
                    Material m = centre.getRelative(dx, dy, dz).getType();
                    if (h.blocks().contains(m)) return h.warmth();
                }
        return 0;
    }

    /** Fog at a point from biome, coast, weather and events (strongest wins). */
    public FogChoice fog(WorldWeather w, Location loc, Snapshot s, ShoreCache shore) {
        Settings.Fog f = settings.fog;
        if (!f.enabled()) return FogChoice.NONE;
        // Deep under the surface (caves, mines) the sky's fog does not reach.
        World world = w.world;
        if (!s.exposed() && world.isChunkLoaded(loc.getBlockX() >> 4, loc.getBlockZ() >> 4)) {
            int ground = s.local().mapped() ? s.local().surfaceY() : world.getHighestBlockYAt(
                loc.getBlockX(), loc.getBlockZ(), org.bukkit.HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (loc.getBlockY() < ground - settings.temperature.undergroundDepth()) return FogChoice.NONE;
        }
        FogChoice event = events.fog(loc);
        if (s.aurora()) return event == null ? FogChoice.NONE : event;
        FogChoice best = FogChoice.NONE;
        double ambient = ambientFog(s.date().timeOfDay(), "heartland".equals(s.local().region()));
        // Biome haze thickens over biome-blend blocks into the biome instead of at its first block.
        int y = loc.getBlockY();
        var biomes = Blend.shares(loc.getX(), loc.getZ(), f.biomeBlend(), (px, pz) -> {
            int bx = (int) Math.floor(px), bz = (int) Math.floor(pz);
            return world.isChunkLoaded(bx >> 4, bz >> 4) ? world.getBiome(bx, y, bz).getKey().toString() : null;
        });
        var byProfile = new HashMap<String, Double>();
        biomes.forEach((key, share) -> {
            Settings.BiomeFog bf = f.biomes().get(key);
            if (bf != null) byProfile.merge(bf.profile(), share * bf.density(), Double::sum);
        });
        for (var e : byProfile.entrySet())
            best = best.max(new FogChoice(e.getKey(), Shapes.clamp01(e.getValue() * s.date().season().fog() * ambient), "biome"));
        double coast = f.shore() ? shore.coastDistance(this, w, loc, s.local().openSea()) : -1;
        boolean unmappedShore = f.shore() && coast < 0 && shore.isShore(this, w, loc);
        return best.max(weatherFog(s.date(), s.local(), s.weather(), coast, unmappedShore, event));
    }

    /**
     * Fog that belongs to the weather rather than to one spot: sea mist by distance from the coast,
     * fog banks and misty days, rain mist and event fog. The same everywhere for every observer, so
     * the web map shows what players meet. Biome haze and the underground cut-off are added per player.
     *
     * @param coast distance to the mapped coast, or −1 unknown
     * @param shore an unmapped coast (beach biome) when coast is unknown
     */
    public FogChoice weatherFog(Calendar.Date date, ClimateSource.Local local, Atmosphere.Sample weather, double coast,
                                boolean shore, FogChoice event) {
        Settings.Fog f = settings.fog;
        if (!f.enabled()) return FogChoice.NONE;
        double seasonFog = date.season().fog();
        double ambient = ambientFog(date.timeOfDay(), "heartland".equals(local.region()));
        FogChoice best = FogChoice.NONE;
        if (f.shore()) {
            if (coast >= 0) {
                // Distance from the coast thickens mist offshore and thins it inland.
                double density = local.openSea()
                    ? coastDensity(coast) * seasonFog * (0.78 + 0.22 * ambient)
                    : f.shoreFloor() * (1 - Shapes.smoothstep(16, 80, coast)) * ambient;
                if (density > 0.01) best = best.max(new FogChoice(f.shoreProfile(), Shapes.clamp01(density), "coast"));
            } else if (shore) {
                best = best.max(new FogChoice(f.shoreProfile(), f.shoreFloor() * ambient, "shore"));
            }
        }
        if (weather.fog() > 0) best = best.max(new FogChoice("mist", weather.fog() * ambient, "fog bank"));
        double rainMist = weather.precipitation() * f.rainMist();
        if (rainMist > 0)
            best = best.max(new FogChoice(weather.storm() >= settings.thresholds.storm() ? f.stormProfile() : "mist", rainMist, "rain"));
        if (event != null) best = best.max(event);
        return best;
    }

    private static double ambientFog(double time, boolean heartland) {
        double day = Shapes.smoothstep(0.015, 0.15, time) * (1 - Shapes.smoothstep(0.40, 0.55, time));
        double dawn = Math.exp(-Math.pow(Math.sin(Math.PI * time), 2) / 0.035);
        return 0.78 + 0.22 * dawn - (heartland ? 0.55 : 0.29) * day;
    }

    private double coastDensity(double distance) {
        double near = settings.fog.shoreFloor();
        double far = settings.fog.shoreDensity();
        double progress = Shapes.smoothstep(16, settings.fog.shoreDistance(), distance);
        return near + (far - near) * progress;
    }

    /** Per-player cache of the coastline test, refreshed after moving 8 blocks. */
    public static final class ShoreCache {
        private int x = Integer.MIN_VALUE, z;
        private boolean value;
        private double coastDistance = -1;
        private int coastX = Integer.MIN_VALUE, coastZ;

        boolean isShore(WeatherService service, WorldWeather w, Location loc) {
            int bx = loc.getBlockX(), bz = loc.getBlockZ();
            if (Math.abs(bx - x) < 8 && Math.abs(bz - z) < 8) return value;
            x = bx;
            z = bz;
            Boolean mapped = service.climate.shore(w.world, bx, bz, service.settings.fog.shoreDistance());
            if (mapped != null) value = mapped;
            else {
                String key = loc.getBlock().getBiome().getKey().getKey();
                value = key.contains("beach") || key.contains("shore") || key.equals("mushroom_fields");
            }
            return value;
        }

        private boolean sea;
        private World cachedWorld;

        double coastDistance(WeatherService service, WorldWeather w, Location loc, boolean openSea) {
            int bx = loc.getBlockX(), bz = loc.getBlockZ();
            if (cachedWorld != w.world || openSea != sea || Math.abs(bx - coastX) >= 8 || Math.abs(bz - coastZ) >= 8) {
                cachedWorld = w.world;
                sea = openSea;
                coastX = bx;
                coastZ = bz;
                Double mapped = service.climate.coastDistance(w.world, bx, bz, openSea ? service.settings.fog.shoreDistance() : 80);
                coastDistance = mapped == null ? -1 : mapped;
            }
            return coastDistance;
        }
    }

    /** Random helper for events. */
    public static double random(double[] range) {
        return Shapes.pick(ThreadLocalRandom.current(), range);
    }
}
