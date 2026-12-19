package net.ucucraft.weather.event;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.api.WeatherEventEndEvent;
import net.ucucraft.weather.api.WeatherEventStartEvent;
import net.ucucraft.weather.events.*;
import net.ucucraft.weather.model.Season;
import net.ucucraft.weather.model.Vec;
import net.ucucraft.weather.util.Specs;
import net.ucucraft.weather.world.FogChoice;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;

/** Schedules, runs and ends events; answers what active events do at a point. */
public final class EventManager implements Listener {
    /** Server ticks between event updates. */
    public static final int TICK = 5;
    /** Random map columns tried per regional rule and check. */
    static final int REGIONAL_TRIES = 24;

    private final WeatherService service;
    private final Logger log;
    private Map<String, EventType> types = Map.of();
    private final Map<World, List<ActiveEvent>> active = new HashMap<>();
    private boolean schedulerEnabled;
    private long checkInterval, minGap;
    private double chance;
    private int maxConcurrent;
    private long nextCheck, nextRegional;
    private net.ucucraft.weather.fx.EventClock clock;

    public EventManager(WeatherService service, Logger log) {
        this.service = service;
        this.log = log;
    }

    public void configure(YamlConfiguration events) {
        service.fluids().lavaMultiplier(events.getDouble("events.volcanic_eruption.lava.damage-multiplier", 1.75));
        schedulerEnabled = events.getBoolean("scheduler.enabled", true);
        checkInterval = Specs.duration(events, "scheduler.check-interval", 60_000);
        chance = events.getDouble("scheduler.chance-per-check", 0.15);
        minGap = Specs.duration(events, "scheduler.min-gap", 15 * 60_000L);
        maxConcurrent = Math.max(1, events.getInt("scheduler.max-concurrent", 2));
        var loaded = new LinkedHashMap<String, EventType>();
        ConfigurationSection root = events.getConfigurationSection("events");
        if (root != null) for (String key : root.getKeys(false)) {
            ConfigurationSection c = root.getConfigurationSection(key);
            if (c == null) continue;
            EventType type = switch (key) {
                case "solar_eclipse" -> new SolarEclipse.Type(key, c, log);
                case "volcanic_eruption" -> new VolcanicEruption.Type(key, c, log);
                case "global_volcanic_eruption" -> null; // Retired key in existing installations.
                case "earthquake" -> new Earthquake.Type(key, c, log);
                case "tsunami" -> new Tsunami.Type(key, c, log);
                case "heat_wave", "cold_snap" -> new TemperatureAnomaly.Type(key, c, log);
                case "sandstorm" -> new Sandstorm.Type(key, c, log);
                case "tornado" -> new net.ucucraft.weather.events.Tornado.Type(key, c, log);
                case "aurora" -> new Aurora.Type(key, c, log);
                case "blood_moon" -> new BloodMoon.Type(key, c, log);
                case "meteor_shower" -> new MeteorShower.Type(key, c, log);
                default -> {
                    log.warning("events." + key + ": unknown event (known: solar_eclipse, blood_moon, volcanic_eruption, tsunami, "
                        + "heat_wave, cold_snap, sandstorm, aurora, meteor_shower, earthquake)");
                    yield null;
                }
            };
            if (type != null) loaded.put(key, type);
        }
        types = loaded;
        nextCheck = nextRegional = 0;
    }

    /** The data pack's event clock, or null without the pack. Reset to 0 here. */
    public void clock(net.ucucraft.weather.fx.EventClock clock) {
        this.clock = clock;
        applyClock();
    }

    public Collection<EventType> types() {
        return types.values();
    }

    public EventType type(String key) {
        return types.get(key);
    }

    public List<ActiveEvent> active(World world) {
        return active.getOrDefault(world, List.of());
    }

    /** Every TICK server ticks. */
    public void tick() {
        for (var list : active.values()) {
            var it = list.iterator();
            while (it.hasNext()) {
                ActiveEvent e = it.next();
                try {
                    e.tick(TICK);
                } catch (RuntimeException ex) {
                    log.severe("Event " + e.key() + " failed and was stopped: " + ex);
                    ex.printStackTrace();
                    e.age = e.durationTicks;
                }
                if (e.finished()) {
                    it.remove();
                    finish(e);
                }
            }
        }
        applyClock();
        long now = System.currentTimeMillis();
        if (schedulerEnabled && now >= nextRegional) {
            nextRegional = now + 1000;
            for (WorldWeather w : service.worlds()) {
                guarded("regional schedules", () -> regional(w, now));
                // Every second, so a sky event starts as its day or night begins.
                guarded("sky events", () -> maybeCelestial(w, now));
            }
        }
        if (schedulerEnabled && now >= nextCheck) {
            nextCheck = now + checkInterval;
            for (WorldWeather w : service.worlds()) guarded("natural events", () -> maybeStart(w, now));
        }
    }

    private final Set<String> warned = new HashSet<>();

    /** A failing start check is logged once and must not stop running events or other checks. */
    private void guarded(String what, Runnable check) {
        try {
            check.run();
        } catch (RuntimeException ex) {
            if (warned.add(what + ex)) log.warning("Event scheduler (" + what + ") failed: " + ex);
        }
    }

    private record Roll(EventType type, RegionalSchedule rule) {}

    /** The highest eclipse level of any world moves the shared event clock. */
    private void applyClock() {
        if (clock == null) return;
        int level = 0;
        for (var list : active.values()) for (ActiveEvent e : list) level = Math.max(level, e.serverEclipseLevel());
        var worlds = Bukkit.getWorlds();
        if (!worlds.isEmpty()) {
            int target = level;
            guarded("event clock", () -> clock.eclipse(worlds.getFirst(), target));
        }
    }

    /** Events that take a slot: sky events don't count toward max-concurrent. */
    private int ordinary(World world) {
        return (int) active(world).stream().filter(e -> !e.celestial()).count();
    }

    private void regional(WorldWeather w, long now) {
        String world = w.world.getName();
        if (ordinary(w.world) >= maxConcurrent || now - service.data().lastEventEnd(world) < minGap) return;
        var rolls = new ArrayList<Roll>();
        for (EventType t : types.values()) {
            if (!t.enabled || running(w.world, t.key)) continue;
            for (var rule : t.schedules)
                if (now >= service.data().cooldownUntil(world, rule.key(t))) rolls.add(new Roll(t, rule));
        }
        if (rolls.isEmpty()) return;
        Collections.shuffle(rolls);
        var random = ThreadLocalRandom.current();
        String season = w.date(service.settings().calendar).season().key();
        for (Roll roll : rolls) {
            var t = roll.type;
            var rule = roll.rule;
            var target = regionalTarget(w, t, rule, season);
            if (target == null) continue;
            service.data().cooldownUntil(world, rule.key(t), now + rule.interval());
            if (random.nextDouble() >= rule.chance()) continue;
            ActiveEvent e = start(t, w, target, false);
            if (e != null) {
                e.schedule = rule;
                return;
            }
        }
    }

    /** Global sampling across the map; biome rules also try players' loaded surroundings. */
    private EventType.Target regionalTarget(WorldWeather w, EventType type, RegionalSchedule rule, String season) {
        var random = ThreadLocalRandom.current();
        var candidates = new ArrayList<Location>();
        Location sampled = EventType.randomColumn(service, w, random, REGIONAL_TRIES,
            at -> rule.accepts(w, at, season) && type.suitableAt(service, w, at));
        if (sampled != null) candidates.add(sampled);
        if (!rule.biomes().isEmpty()) {
            var players = new ArrayList<>(w.world.getPlayers());
            Collections.shuffle(players);
            for (var player : players) candidates.add(player.getLocation());
        }
        for (Location at : candidates) {
            if (!rule.accepts(w, at, season) || !type.suitableAt(service, w, at)) continue;
            if (type instanceof VolcanicEruption.Type volcano) {
                var target = volcano.nearbyTarget(service, w, at);
                if (target != null) return target;
            } else return type.forcedTarget(service, w, at);
        }
        return null;
    }

    /**
     * One roll per eligible day or night for each sky event, whether or not anyone is out to see
     * it. A quiet sky doesn't delay other events. Only one sky event runs at a time; the blood moon
     * rolls before the aurora.
     */
    private void maybeCelestial(WorldWeather w, long now) {
        if (active(w.world).stream().anyMatch(ActiveEvent::celestial)) return;
        String name = w.world.getName();
        var random = ThreadLocalRandom.current();
        var sky = types.values().stream().filter(t -> t instanceof CelestialType).map(t -> (CelestialType) t)
            .sorted(Comparator.comparingInt(t -> t instanceof Aurora.Type ? 1 : 0)).toList();
        for (CelestialType t : sky) {
            if (!t.enabled || !t.schedules.isEmpty() || !t.rollWindow(w)) continue;
            long period = t.period(w);
            if (service.data().rolled(name, t.key) == period || (t.cooldown > 0 && now < service.data().cooldownUntil(name, t.key)))
                continue;
            var target = t.pickTarget(service, w, random);
            if (target == null) continue;
            service.data().rolled(name, t.key, period);
            if (random.nextDouble() < t.chance && start(t, w, target, false) != null) return;
        }
    }

    private void maybeStart(WorldWeather w, long now) {
        var random = ThreadLocalRandom.current();
        if (ordinary(w.world) >= maxConcurrent) return;
        if (now - service.data().lastEventEnd(w.world.getName()) < minGap) return;
        if (random.nextDouble() >= chance) return;
        Season season = w.date(service.settings().calendar).season();
        var candidates = new ArrayList<EventType>();
        var weights = new ArrayList<Double>();
        for (EventType t : types.values()) {
            if (t.celestial() || !t.schedules.isEmpty()) continue;
            if (!t.enabled || running(w.world, t.key) || now < service.data().cooldownUntil(w.world.getName(), t.key)) continue;
            double weight = t.weight * season.event(t.key);
            if (weight > 0) {
                candidates.add(t);
                weights.add(weight);
            }
        }
        // Up to three picks: an event may have no valid target right now.
        for (int attempt = 0; attempt < 3 && !candidates.isEmpty(); attempt++) {
            double total = weights.stream().mapToDouble(Double::doubleValue).sum(), pick = random.nextDouble(total);
            int i = 0;
            while (i < candidates.size() - 1 && (pick -= weights.get(i)) >= 0) i++;
            EventType t = candidates.remove(i);
            weights.remove(i);
            EventType.Target target = t.pickTarget(service, w, random);
            if (target != null && start(t, w, target, false) != null) return;
        }
    }

    public boolean running(World world, String key) {
        return active(world).stream().anyMatch(e -> e.key().equals(key));
    }

    /** Starts an event. Returns null if cancelled by another plugin. */
    public ActiveEvent start(EventType type, WorldWeather w, EventType.Target target, boolean forced) {
        var random = ThreadLocalRandom.current();
        long millis = type.durationMillis(w, random);
        var start = new WeatherEventStartEvent(w.world, type.key, target.center(), target.center() == null ? 0 : type.radius(), millis);
        Bukkit.getPluginManager().callEvent(start);
        if (start.isCancelled()) return null;
        ActiveEvent e = type.create(service, w, target, Math.max(TICK, millis / 50));
        if (e == null) return null;
        e.start();
        if (type instanceof CelestialType sky) service.data().rolled(w.world.getName(), type.key, sky.period(w));
        active.computeIfAbsent(w.world, k -> new ArrayList<>()).add(e);
        log.info("Event " + type.key + " started in " + w.world.getName() + (target.center() == null ? "" : " at "
            + target.center().getBlockX() + " " + target.center().getBlockZ()) + (forced ? " (forced)" : ""));
        return e;
    }

    private void finish(ActiveEvent e) {
        try {
            e.end();
        } catch (RuntimeException ex) {
            log.severe("Event " + e.key() + " failed while ending: " + ex);
        }
        long now = System.currentTimeMillis();
        if (e.schedule == null) service.data().cooldownUntil(e.world.getName(), e.key(), now + e.type.cooldown);
        else {
            String key = e.schedule.key(e.type);
            service.data().cooldownUntil(e.world.getName(), key,
                Math.max(service.data().cooldownUntil(e.world.getName(), key), now + e.schedule.cooldown()));
        }
        if (!e.celestial()) service.data().lastEventEnd(e.world.getName(), now);
        Bukkit.getPluginManager().callEvent(new WeatherEventEndEvent(e.world, e.key(), e.center));
    }

    /** Stops events of a key (or all with null) in a world. Returns how many stopped. */
    public int stop(World world, String key) {
        var list = active.get(world);
        if (list == null) return 0;
        int n = 0;
        var it = list.iterator();
        while (it.hasNext()) {
            ActiveEvent e = it.next();
            if (key == null || e.key().equals(key)) {
                it.remove();
                finish(e);
                n++;
            }
        }
        if (list.isEmpty()) active.remove(world);
        return n;
    }

    public void stopAll() {
        for (World w : new ArrayList<>(active.keySet())) stop(w, null);
        applyClock();
    }

    public double temperature(World world, double x, double z) {
        double sum = 0;
        for (ActiveEvent e : active(world)) if (e.covers(x, z)) sum += e.temperature(x, z);
        return sum;
    }

    public boolean auroraAt(Location at) {
        for (ActiveEvent e : active(at.getWorld())) if (e instanceof Aurora && e.covers(at)) return true;
        return false;
    }

    public FogChoice fog(Location at) {
        FogChoice best = null;
        for (ActiveEvent e : active(at.getWorld())) {
            FogChoice f = e.covers(at) ? e.fog(at.getX(), at.getZ()) : null;
            if (f != null && (best == null || f.density() > best.density())) best = f;
        }
        return best;
    }

    public Vec wind(World world, double x, double z) {
        Vec sum = null;
        for (ActiveEvent e : active(world)) {
            Vec v = e.covers(x, z) ? e.wind(x, z) : null;
            if (v != null) sum = sum == null ? v : sum.plus(v);
        }
        return sum;
    }

    /** The strongest event sky at a player; an eclipse outranks an aurora. */
    public net.ucucraft.weather.fx.SkyFx.Look sky(org.bukkit.entity.Player p) {
        net.ucucraft.weather.fx.SkyFx.Look best = null;
        for (ActiveEvent e : active(p.getWorld())) {
            var look = e.sky(p);
            if (look == null || look.strength() <= 0) continue;
            if (best == null || look.kind().ordinal() < best.kind().ordinal()
                    || (look.kind() == best.kind() && look.strength() > best.strength())) best = look;
        }
        return best;
    }

    public List<String> at(Location loc) {
        var out = new ArrayList<String>();
        for (ActiveEvent e : active(loc.getWorld())) if (e.covers(loc)) out.add(e.key());
        return out;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent event) {
        for (ActiveEvent e : active(event.getLocation().getWorld())) e.onCreatureSpawn(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBed(org.bukkit.event.player.PlayerBedEnterEvent event) {
        for (ActiveEvent e : active(event.getPlayer().getWorld())) e.onBedEnter(event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onChangeBlock(EntityChangeBlockEvent event) {
        for (ActiveEvent e : active(event.getBlock().getWorld())) e.onEntityChangeBlock(event);
    }
}
