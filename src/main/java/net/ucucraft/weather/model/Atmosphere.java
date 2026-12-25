package net.ucucraft.weather.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * The moving weather of one world: a few dozen systems (showers, fronts, thunderstorms,
 * cyclones, fog banks) steered by the prevailing wind. Local weather is sampled
 * analytically from the systems around a point, so there is no grid to update.
 */
public final class Atmosphere {
    /** What the map is like at a point; backed by the Natural Resources raster or a fallback. */
    public interface Probe {
        Belt belt(double x, double z);

        /** Region key, or null for open sea or unknown. */
        String region(double x, double z);

        /** True over open sea; false when unknown. */
        boolean openSea(double x, double z);
    }

    /** Local weather at a point. */
    public record Sample(double precipitation, double storm, double fog, double cloud, Vec wind) {
        public static final Sample CLEAR = new Sample(0, 0, 0, 0, Vec.ZERO);

        public double windStrength() {
            return wind.length();
        }
    }

    /** Variation of the prevailing wind over time. */
    public record WindSettings(double swingDegrees, double periodMinutes, double gustiness, double blocksPerSecond) {}

    public record Bounds(double minX, double minZ, double maxX, double maxZ) {
        public boolean contains(double x, double z, double margin) {
            return x >= minX - margin && x <= maxX + margin && z >= minZ - margin && z <= maxZ + margin;
        }
    }

    private final List<WeatherSystem> systems = new ArrayList<>();
    private final Probe probe;
    private Climate climate;
    private List<SystemType> types;
    private WindSettings wind;
    private Bounds bounds;
    private int spawnTries;
    /** Test override for the prevailing wind; null for the climate's wind. */
    private Vec windOverride;
    /** Radius over which belt and region climate blend across their borders; 0 for hard edges. */
    private double blend;

    public Atmosphere(Probe probe, Climate climate, List<SystemType> types, WindSettings wind, Bounds bounds, int spawnTries) {
        this.probe = probe;
        configure(climate, types, wind, bounds, spawnTries);
    }

    public void configure(Climate climate, List<SystemType> types, WindSettings wind, Bounds bounds, int spawnTries) {
        this.climate = climate;
        this.types = List.copyOf(types);
        this.wind = wind;
        this.bounds = bounds;
        this.spawnTries = Math.max(1, spawnTries);
    }

    public Collection<WeatherSystem> systems() {
        return systems;
    }

    public List<SystemType> types() {
        return types;
    }

    public Bounds bounds() {
        return bounds;
    }

    public SystemType type(String key) {
        for (SystemType t : types) if (t.key().equalsIgnoreCase(key)) return t;
        return null;
    }

    public void windOverride(Vec wind) {
        this.windOverride = wind;
    }

    public Vec windOverride() {
        return windOverride;
    }

    /** Blocks over which belt and region climate fade into their neighbours (see {@link Blend}). */
    public void blend(double radius) {
        this.blend = Math.max(0, radius);
    }

    public double blend() {
        return blend;
    }

    public Probe probe() {
        return probe;
    }

    /** The belt and region of a column, the key belt and region climate blend by. */
    private record Spot(Belt belt, String region) {}

    /** Prevailing wind at a point, without the systems' own wind. */
    public Vec prevailing(double x, double z, double seconds) {
        if (windOverride != null) return windOverride;
        return prevailing(probe.belt(x, z), probe.region(x, z), seconds);
    }

    private Vec prevailing(Belt belt, String region, double seconds) {
        Climate.BeltClimate b = climate.belt(belt);
        double period = Math.max(1, wind.periodMinutes()) * 60;
        double phase = 2 * Math.PI * seconds / period;
        double from = b.windFrom() + wind.swingDegrees() * Math.sin(phase + belt.ordinal() * 0.7);
        double strength = b.windStrength() * climate.region(region).wind()
            * (1 - wind.gustiness() + wind.gustiness() * (0.5 + 0.5 * Math.sin(phase * 1.618 + belt.ordinal())));
        return Vec.fromCompass(from).times(strength);
    }

    /**
     * Advances every system by dt seconds: moves it with the steering wind, ages it, weakens
     * sea-only systems over land, and drops systems that expired or left the map.
     */
    public void step(double dt, double seconds) {
        double margin = 0;
        for (WeatherSystem s : systems) margin = Math.max(margin, s.radius);
        var it = systems.iterator();
        while (it.hasNext()) {
            WeatherSystem s = it.next();
            Vec steer = prevailing(s.x, s.z, seconds).times(s.type.speed() * wind.blocksPerSecond());
            s.velocity = steer.plus(new Vec(0, -s.type.poleward()));
            s.x += s.velocity.x() * dt;
            s.z += s.velocity.z() * dt;
            s.age += dt;
            if (s.type.overSea() && !probe.openSea(s.x, s.z) && probe.region(s.x, s.z) != null)
                s.decay *= Math.pow(0.5, dt / 300);         // halves every 5 minutes over land
            if (s.expired() || !bounds.contains(s.x, s.z, s.radius + 512)) it.remove();
        }
    }

    /**
     * Tries to spawn systems up to each type's target for the season.
     *
     * @param season   current season (type multipliers)
     * @param swing    seasonal swing, −1 coldest … +1 hottest (drives monsoon wetness)
     * @param warmup   if true, give new systems a random age (filling the sky at startup)
     */
    public int spawn(Season season, double swing, RandomGenerator random, boolean warmup) {
        int spawned = 0;
        for (SystemType type : types) {
            double target = type.maxCount() * season.system(type.key());
            long alive = systems.stream().filter(s -> s.type.key().equals(type.key())).count();
            int want = (int) Math.floor(target) + (random.nextDouble() < target - Math.floor(target) ? 1 : 0);
            for (long n = alive; n < want; n++) {
                WeatherSystem s = trySpawn(type, swing, random);
                if (s == null) break;
                if (warmup) s.age = random.nextDouble() * s.lifeSeconds * 0.7;
                spawned++;
            }
        }
        return spawned;
    }

    private WeatherSystem trySpawn(SystemType type, double swing, RandomGenerator random) {
        for (int i = 0; i < spawnTries; i++) {
            double x = random.nextDouble(bounds.minX(), bounds.maxX());
            double z = random.nextDouble(bounds.minZ(), bounds.maxZ());
            Belt belt = probe.belt(x, z);
            if (!type.belts().isEmpty() && !type.belts().contains(belt)) continue;
            if (type.overSea() && !probe.openSea(x, z)) continue;
            if (random.nextDouble() < type.chance() * climateFactor(type, belt, probe.region(x, z), swing))
                return add(type, x, z, random);
        }
        return null;
    }

    /** How strongly the climate at a point favours a system type. */
    public double climateFactor(SystemType type, Belt belt, String region, double swing) {
        Climate.BeltClimate b = climate.belt(belt);
        Climate.RegionClimate r = climate.region(region);
        return switch (type.climate()) {
            case "storminess" -> b.storminess() * r.storminess() * (1 + 0.5 * b.monsoon() * swing);
            case "fog" -> b.fog() * r.fog();
            default -> b.wetness() * r.wetness() * Math.max(0, 1 + b.monsoon() * swing);
        };
    }

    public WeatherSystem add(SystemType type, double x, double z, RandomGenerator random) {
        var s = new WeatherSystem(type, x, z, Shapes.pick(random, type.radius()), Shapes.pick(random, type.intensity()),
            Shapes.pick(random, type.lifeMinutes()) * 60);
        systems.add(s);
        return s;
    }

    public void clear() {
        systems.clear();
    }

    /** Local weather at a point. */
    public Sample sample(double x, double z, double seconds) {
        double dry = 1, storm = 0, fog = 0, cloud = 0;
        Vec extra = Vec.ZERO;
        for (WeatherSystem s : systems) {
            double dx = x - s.x, dz = z - s.z;
            if (Math.abs(dx) >= s.radius || Math.abs(dz) >= s.radius) continue;
            double d = Math.hypot(dx, dz);
            double k = s.profile(d) * s.strength();
            if (k <= 0) continue;
            dry *= 1 - Shapes.clamp01(s.type.precipitation() * k);
            storm = Math.max(storm, s.type.storm() * k);
            fog = Math.max(fog, s.type.fog() * k);
            cloud = Math.max(cloud, Math.min(1, k * (s.type.precipitation() > 0 ? 1.2 : 0.6)));
            double speed = s.velocity.length();
            if (speed > 1e-6 && s.type.wind() > 0) extra = extra.plus(s.velocity.times(s.type.wind() * k / speed));
            if (s.type.spin() != 0 && d > 1) {
                // Counter-clockwise seen from above with north up: tangent of (dx, dz) is (dz, −dx).
                extra = extra.plus(new Vec(dz / d, -dx / d).times(s.type.spin() * k));
            }
        }
        // Region wetness, fog and wind, and the belt's wind, fade across borders instead of
        // switching at the line, so a shower or a breeze doesn't stop dead at a region edge.
        double wetness = 0, fogScale = 0;
        Vec base = windOverride != null ? windOverride : Vec.ZERO;
        for (var e : Blend.shares(x, z, blend, (px, pz) -> new Spot(probe.belt(px, pz), probe.region(px, pz))).entrySet()) {
            Spot spot = e.getKey();
            double share = e.getValue();
            Climate.RegionClimate region = climate.region(spot.region());
            wetness += share * region.wetness();
            fogScale += share * region.fog();
            if (windOverride == null) base = base.plus(prevailing(spot.belt(), spot.region(), seconds).times(share));
        }
        double precipitation = Shapes.clamp01((1 - dry) * wetness);
        return new Sample(precipitation, storm, Shapes.clamp01(fog * fogScale), cloud, base.plus(extra));
    }
}
