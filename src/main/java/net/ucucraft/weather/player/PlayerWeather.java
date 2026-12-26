package net.ucucraft.weather.player;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.ucucraft.weather.fx.Displays;
import net.ucucraft.weather.fx.FxTimeline;
import net.ucucraft.weather.fx.PackBuilder;
import org.bukkit.entity.ItemDisplay;
import org.joml.Vector3f;
import net.ucucraft.weather.Settings;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.model.Conditions;
import net.ucucraft.weather.model.Shapes;
import net.ucucraft.weather.model.Vec;
import net.ucucraft.weather.util.Specs.EffectSpec;
import net.ucucraft.weather.world.FogChoice;
import net.ucucraft.weather.world.Snapshot;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.NamespacedKey;
import org.bukkit.WeatherType;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.attribute.AttributeModifier;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Delivers the local weather to each player: rain or snow (per-player weather), snow
 * particles, fog mist, wind streaks and sound, lightning nearby, buffs and debuffs, and the
 * debug HUD. Sky transitions and particles use the cached player state between samples.
 */
public final class PlayerWeather implements Listener {
    /** Cached per-player state. */
    /** Ticks between two updates of the sun pieces (updateSky), and of each glide between them. */
    private static final int GLIDE = 2;

    static final class State {
        Snapshot snapshot;
        FogChoice fog = FogChoice.NONE;
        FogChoice fogOverride;
        FogChoice desired = FogChoice.NONE;
        FogChoice stable = FogChoice.NONE;
        String pending;
        int pendingTicks;
        /** Ticks saved towards the next fog level step; one step costs fade-seconds × 20 / levels. */
        double fadeBudget;
        net.ucucraft.weather.fx.SkyFx.Look sky;
        net.ucucraft.weather.fx.SkyFx.Look skyOverride;
        ItemDisplay corona, moon, bloodMoon;
        int bloodTint = -1;
        List<ItemDisplay> riding = List.of();
        int rideAge;
        Boolean raining;
        boolean snowing;
        boolean debug;
        double speedModifier;
        long lastWindSound;
        boolean windSounding;
        /** When the player went under cover, or 0 while exposed. */
        long shelteredSince;
        final WeatherService.ShoreCache shore = new WeatherService.ShoreCache();
    }

    private final WeatherService service;
    private final NamespacedKey windKey;
    private final Map<UUID, State> states = new HashMap<>();

    private final net.ucucraft.weather.fx.Riders riders = new net.ucucraft.weather.fx.Riders(org.bukkit.Bukkit.getLogger());
    private Gear gear;

    /** Season and weather items: clothing, umbrella, boots. Null without UcucraftItems support. */
    public void gear(Gear gear) {
        this.gear = gear;
    }

    public PlayerWeather(WeatherService service, NamespacedKey windKey) {
        this.service = service;
        this.windKey = windKey;
    }

    public Snapshot last(Player p) {
        State s = states.get(p.getUniqueId());
        return s == null ? null : s.snapshot;
    }

    public FogChoice lastFog(Player p) {
        State s = states.get(p.getUniqueId());
        return s == null ? null : s.fog;
    }

    public boolean debugging(Player p) {
        State s = states.get(p.getUniqueId());
        return s != null && s.debug;
    }

    public boolean toggleDebug(Player p, Boolean on) {
        State s = states.computeIfAbsent(p.getUniqueId(), k -> new State());
        s.debug = on != null ? on : !s.debug;
        if (!s.debug) p.sendActionBar(Component.empty());
        return s.debug;
    }

    /** Forces a fog profile and density for one player (test aid); null clears it. */
    public void fogOverride(Player p, FogChoice fog) {
        states.computeIfAbsent(p.getUniqueId(), k -> new State()).fogOverride = fog;
    }

    /** Forces an event sky for one player (test aid); null clears it. */
    public void skyOverride(Player p, net.ucucraft.weather.fx.SkyFx.Look look) {
        states.computeIfAbsent(p.getUniqueId(), k -> new State()).skyOverride = look;
    }

    // State update

    public void update() {
        Settings st = service.settings();
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            WorldWeather w = service.of(p.getWorld());
            State s = states.computeIfAbsent(p.getUniqueId(), k -> new State());
            if (w == null) {
                if (gear != null) gear.forget(p);
                reset(p, s);
                continue;
            }
            Location loc = p.getLocation();
            Snapshot snap = service.snapshot(w, loc, true);
            if (gear != null) {
                snap = gear.dress(p, snap, st.thresholds);
                gear.aurora(p, snap);
                gear.wings(p, snap);
            }
            s.snapshot = snap;
            s.desired = s.fogOverride != null ? s.fogOverride : service.fog(w, loc, snap, s.shore);
            s.sky = s.skyOverride != null ? s.skyOverride : service.events().sky(p);
            precipitation(p, s, snap, st);
            lightning(p, w, snap, st);
            if (st.effects.enabled()) effects(p, s, snap, st);
            else removeSpeed(p, s);
            windSound(p, s, snap, st);
            if (s.debug) hud(p, s, w);
        }
    }

    /**
     * A short hold rejects one-sample biome changes. Fog moves one density level at a time, at most
     * one level per fade-seconds × 20 / levels ticks, so it rolls in and lifts instead of snapping.
     * Only the timeline slot changes between samples.
     */
    public void updateSky() {
        if (service.fx() == null) return;
        int levels = service.settings().fog.levels();
        double stepTicks = service.settings().fog.fadeSeconds() * 20 / levels;
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s == null || s.snapshot == null) continue;
            // The sun pieces follow the sun every update, so they glide with it instead of jumping.
            if (s.sky != null) s.sky = s.skyOverride != null ? s.skyOverride : service.events().sky(p);
            celestial(p, s);
            FogChoice target = s.desired;
            if (!Objects.equals(s.pending, target.profile())) {
                s.pending = target.profile();
                s.pendingTicks = 0;
            }
            if (Objects.equals(target.profile(), s.stable.profile()) || s.fogOverride != null || s.pendingTicks >= 14) {
                s.stable = target;
            } else s.pendingTicks += 2;

            s.fadeBudget = Math.min(s.fadeBudget + 2, Math.max(2, stepTicks));
            if (s.fogOverride == null && s.fadeBudget < stepTicks) {
                service.fx().sky().apply(p, s.fog, s.sky);
                continue;
            }
            FogChoice before = s.fog;
            // Fade to the shared lightest shade before changing hue. Stay on the current
            // level near a rounding boundary so tiny changes don't keep flipping the clock.
            int level = (int)Math.round(s.fog.density() * levels);
            boolean switchHue = !Objects.equals(s.fog.profile(), s.stable.profile());
            if (switchHue && level > 1) {
                s.fog = new FogChoice(s.fog.profile(), (level - 1.0) / levels, s.fog.source());
            } else {
                double delta = s.stable.density() * levels - level;
                if (switchHue && s.stable.density() * levels > 0.62) level = 1;
                else if (Math.abs(delta) > 0.62) level += delta > 0 ? 1 : -1;
                s.fog = level <= 0 ? FogChoice.NONE : new FogChoice(s.stable.profile(), level / (double) levels, s.stable.source());
            }
            if (before.density() != s.fog.density() || !Objects.equals(before.profile(), s.fog.profile()))
                s.fadeBudget = Math.max(0, s.fadeBudget - stepTicks);
            service.fx().sky().apply(p, s.fog, s.sky);
        }
    }

    /**
     * Sun and moon pieces drawn by the pack in front of the vanilla sky, 64 blocks out along the
     * sun's or moon's direction: the eclipse moon sliding across the sun, the corona while the
     * timeline hides the sun at totality, and the blood moon over the vanilla moon.
     */
    private void celestial(Player p, State state) {
        var fx = service.fx();
        var look = state.sky;
        boolean pack = fx.hasPack(p);
        // Aim where the sun will be when this glide ends, so the pieces keep up with it.
        double angle = FxTimeline.sunRadians(p.getWorld().getTime() + GLIDE);
        float sx = (float) -Math.sin(angle), sy = (float) Math.cos(angle);
        Location anchor = p.getEyeLocation();
        anchor.setYaw(0);
        anchor.setPitch(0);

        Integer slot = fx.sky().slot(p);
        var layout = fx.sky().layout();
        boolean eclipse = pack && look != null && look.kind() == net.ucucraft.weather.fx.SkyFx.Look.Kind.ECLIPSE && sy > -0.15;
        boolean totality = eclipse && slot != null && layout != null && slot >= layout.eclipseSlot(FxTimeline.TOTALITY)
            && slot <= layout.eclipseSlot(FxTimeline.ECLIPSE_LEVELS);
        if (totality) {
            state.corona = ensure(p, state.corona, PackBuilder.ECLIPSE, anchor);
            sky(p, state.corona, sx, sy, PackBuilder.SKY_DISTANCE, new Vector3f(), PackBuilder.CORONA_WIDTH);
        } else state.corona = remove(state.corona);

        if (eclipse && look.coverage() > 0) {
            // The moon crosses along the sun's path, tilted a little so it passes off-centre.
            float tx = (float) -Math.cos(angle), ty = (float) -Math.sin(angle);
            float reach = (float) (look.moon() * (PackBuilder.MOON_WIDTH + 9.6) / 2);
            var offset = new Vector3f(tx * 0.95f, ty * 0.95f, 0.31f).normalize().mul(reach);
            state.moon = ensure(p, state.moon, PackBuilder.ECLIPSE_MOON, anchor);
            sky(p, state.moon, sx, sy, PackBuilder.SKY_DISTANCE - 1, offset, PackBuilder.MOON_WIDTH);
        } else state.moon = remove(state.moon);

        if (pack && look != null && look.kind() == net.ucucraft.weather.fx.SkyFx.Look.Kind.BLOOD_MOON && -sy > -0.15) {
            boolean fresh = state.bloodMoon == null || !state.bloodMoon.isValid();
            state.bloodMoon = ensure(p, state.bloodMoon, PackBuilder.BLOOD_MOON, anchor);
            if (fresh) state.bloodTint = -1;
            sky(p, state.bloodMoon, -sx, -sy, PackBuilder.SKY_DISTANCE, new Vector3f(), PackBuilder.BLOOD_MOON_WIDTH);
            // From pale to blood red as the event deepens, in 16 steps so the item changes rarely.
            int step = (int) Math.round(Shapes.clamp01(look.strength()) * 16);
            if (step != state.bloodTint) {
                state.bloodTint = step;
                Displays.tint(state.bloodMoon, org.bukkit.Color.fromRGB(FxTimeline.lerpRgb(0xF2EEE4, 0xC8160E, step / 16.0)));
            }
        } else state.bloodMoon = remove(state.bloodMoon);
        ride(p, state);
    }

    /**
     * Mounts the pieces on the player's client. Repeated every second, and right after a change,
     * because the client forgets riders when the player respawns or a real passenger gets on or off.
     */
    private void ride(Player p, State state) {
        var pieces = java.util.stream.Stream.of(state.corona, state.moon, state.bloodMoon).filter(Objects::nonNull).toList();
        if (!pieces.equals(state.riding)) {
            state.riding = pieces;
            state.rideAge = 0;
        }
        if (pieces.isEmpty()) return;
        if (state.rideAge < 3 || state.rideAge % (20 / GLIDE) == 0) riders.mount(p, pieces);
        state.rideAge++;
    }

    private ItemDisplay ensure(Player p, ItemDisplay d, String model, Location anchor) {
        var fx = service.fx();
        if (d == null || !d.isValid() || d.getWorld() != p.getWorld()) {
            remove(d);
            d = fx.displays().model(anchor, model);
            d.setTeleportDuration(GLIDE);
            fx.displays().show(d, p);
        }
        // The client draws a rider exactly where its own player is. A piece that is moved after the
        // player instead always arrives a few ticks late and slides off the sun with every step. A
        // rider's own position only has to stay within the range the server sends it at.
        if (!riders.works() || d.getLocation().distanceSquared(anchor) > 24 * 24) d.teleport(anchor);
        return d;
    }

    /** Places a 3-block pack sheet at a distance along a sky direction (x up-east, y up), facing the eye. */
    private void sky(Player p, ItemDisplay d, float dx, float dy, float distance, Vector3f offset, float width) {
        // Passengers sit on top of the player's head; the sky is measured from the eyes.
        float eye = riders.works() ? (float) (p.getEyeHeight() - p.getHeight()) : 0;
        var at = new Vector3f(dx * distance, dy * distance + eye, 0).add(offset);
        Displays.transform(d, at, (float) Math.PI / 2, (float) Math.atan2(-dy, dx), new Vector3f(width / 3, width / 3, 1), GLIDE);
    }

    private ItemDisplay remove(ItemDisplay d) {
        if (d != null) service.fx().displays().remove(d);
        return null;
    }

    private void removeDisc(State state) {
        state.corona = remove(state.corona);
        state.moon = remove(state.moon);
        state.bloodMoon = remove(state.bloodMoon);
    }

    private void precipitation(Player p, State s, Snapshot snap, Settings st) {
        boolean wet = snap.weather().precipitation() >= st.thresholds.rain();
        boolean coldEnough = snap.conditions().contains(Conditions.SNOW);
        // The client draws snow or rain from the biome; where the biome would draw rain but our
        // temperature says snow, show snow particles instead of rain.
        boolean biomeRains = p.getLocation().getBlock().getTemperature() >= 0.15;
        boolean particleSnow = wet && coldEnough && biomeRains;
        boolean downfall = wet && !particleSnow;
        if (s.raining == null || s.raining != downfall) {
            p.setPlayerWeather(downfall ? WeatherType.DOWNFALL : WeatherType.CLEAR);
            s.raining = downfall;
        }
        s.snowing = particleSnow;
    }

    private void lightning(Player p, WorldWeather w, Snapshot snap, Settings st) {
        double storm = snap.weather().storm();
        if (storm < st.thresholds.storm()) return;
        double chance = storm * st.rain.lightningPerMinute() * st.performance.playerInterval() / 1200.0;
        var random = ThreadLocalRandom.current();
        if (random.nextDouble() >= chance) return;
        double a = random.nextDouble(Math.PI * 2), d = Shapes.pick(random, st.rain.lightningDistance());
        int x = p.getLocation().getBlockX() + (int) Math.round(Math.cos(a) * d);
        int z = p.getLocation().getBlockZ() + (int) Math.round(Math.sin(a) * d);
        World world = w.world;
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
        Location at = world.getHighestBlockAt(x, z).getLocation().add(0.5, 1, 0.5);
        if (st.rain.realLightning()) world.strikeLightning(at);
        else world.strikeLightningEffect(at);
    }

    private void effects(Player p, State s, Snapshot snap, Settings st) {
        if (p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR) {
            removeSpeed(p, s);
            return;
        }
        int ticks = st.performance.playerInterval() * 2 + 60;
        boolean exposed = snap.exposed() && (gear == null || !gear.sheltered(p));
        boolean surefooted = gear != null && gear.surefooted(p);
        var conditions = snap.conditions();
        if (surefooted && conditions.contains(Conditions.SLIPPERY)) {
            var set = java.util.EnumSet.noneOf(Conditions.class);
            set.addAll(conditions);
            set.remove(Conditions.SLIPPERY);
            conditions = set;
        }
        if (gear != null) gear.footing(p, st.performance.playerInterval() + 10);
        for (Settings.Rule rule : st.effects.rules()) {
            if (!rule.matches(conditions, exposed, snap.felt())) continue;
            for (EffectSpec e : rule.effects()) e.apply(p, ticks);
            if (rule.freezeTicks() > 0)
                p.setFreezeTicks(Math.min(p.getMaxFreezeTicks() + 40, p.getFreezeTicks() + rule.freezeTicks()));
            if (rule.exhaustion() > 0) p.setExhaustion(p.getExhaustion() + rule.exhaustion());
        }
        if (snap.exposed() && !surefooted && p.isOnGround() && p.isSprinting() && !p.isSneaking() && !p.isFlying()
                && !p.isInsideVehicle() && !p.isInWater() && snap.conditions().contains(Conditions.SLIPPERY)) {
            var v = p.getVelocity();
            double speed = Math.hypot(v.getX(), v.getZ());
            if (speed > 0.08 && speed < 0.38) {
                double factor = Math.min(1.18, 0.38 / speed);
                p.setVelocity(v.setX(v.getX() * factor).setZ(v.getZ() * factor));
            }
        }
        if (snap.exposed() && p.isSprinting() && snap.date().season().key().equals("summer")
                && snap.conditions().contains(Conditions.HEAT))
            p.setExhaustion(p.getExhaustion() + 0.004f * st.performance.playerInterval());
        speed(p, s, snap, st.effects.windSpeed());
    }

    private void speed(Player p, State s, Snapshot snap, Settings.WindSpeed ws) {
        double value = 0;
        double strength = snap.weather().windStrength();
        if (ws.enabled() && snap.exposed() && strength >= ws.min() && !p.isFlying() && !p.isGliding()) {
            Vec wind = snap.weather().wind().times(1 / strength);
            Vec facing = new Vec(-Math.sin(Math.toRadians(p.getYaw())), Math.cos(Math.toRadians(p.getYaw())));
            double align = facing.dot(wind);
            double scale = Shapes.clamp01((strength - ws.min()) / Math.max(0.01, 1 - ws.min()));
            value = align >= 0 ? ws.tailwind() * align * scale : -ws.headwind() * align * scale;
        }
        if (Math.abs(value - s.speedModifier) < 0.005) return;
        AttributeInstance attr = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr == null) return;
        attr.removeModifier(windKey);
        if (Math.abs(value) >= 0.005)
            attr.addTransientModifier(new AttributeModifier(windKey, value, AttributeModifier.Operation.MULTIPLY_SCALAR_1));
        s.speedModifier = value;
    }

    private void removeSpeed(Player p, State s) {
        if (s.speedModifier == 0) return;
        AttributeInstance attr = p.getAttribute(Attribute.MOVEMENT_SPEED);
        if (attr != null) attr.removeModifier(windKey);
        s.speedModifier = 0;
    }

    /** How far below wind.sound.min-strength a playing wind sound keeps going. */
    private static final double WIND_SOUND_RELEASE = 0.1;
    /** How long under cover before a playing wind sound stops. */
    private static final long WIND_SHELTER_MILLIS = 2000;

    /**
     * Wind ambience while exposed and windy. It starts at min-strength and keeps going until the
     * wind drops a little below it, so gusts around the threshold don't toggle it, and brief cover
     * (a tree, an overhang) doesn't cut it: it stops after two seconds under a roof. The sound is
     * attached to the player, so walking, running or riding doesn't leave it behind.
     */
    private void windSound(Player p, State s, Snapshot snap, Settings st) {
        var sound = st.windFx.sound();
        if (sound == null) return;
        boolean pack = service.fx() != null && service.fx().hasPack(p);
        long now = System.currentTimeMillis();
        if (snap.exposed()) s.shelteredSince = 0;
        else if (s.shelteredSince == 0) s.shelteredSince = now;
        boolean windy = snap.weather().windStrength() >= st.windFx.soundMin() - (s.windSounding ? WIND_SOUND_RELEASE : 0);
        boolean sheltered = s.shelteredSince != 0 && (!s.windSounding || now - s.shelteredSince >= WIND_SHELTER_MILLIS);
        if (!windy || sheltered) {
            if (s.windSounding) sound.stop(p);
            s.windSounding = false;
            s.lastWindSound = 0;
            return;
        }
        if (!snap.exposed() || now - s.lastWindSound < Math.max(1000, sound.intervalMillis())) return;
        s.lastWindSound = now;
        s.windSounding = true;
        sound.follow(p, pack);
    }

    private void hud(Player p, State s, WorldWeather w) {
        Snapshot snap = s.snapshot;
        var local = snap.local();
        String where = (local.region() != null ? local.region() : local.openSea() ? "open sea" : "?") + " · " + local.belt().key()
            + (local.mapped() ? "" : "*");
        Vec wind = snap.weather().wind();
        String text = String.format(Locale.ROOT, "%s | %.1f°C | %s | p%.2f s%.2f f%.2f(%s) | wind %.2f→%s | %s d%d%s",
            where, snap.felt(), Conditions.headline(snap.conditions()).key(), snap.weather().precipitation(),
            snap.weather().storm(), s.fog.density(), s.fog.source(), wind.length(), Vec.compass(wind.heading()),
            snap.date().season().key(), snap.date().dayOfSeason() + 1, snap.exposed() ? "" : " (sheltered)");
        p.sendActionBar(Component.text(text, NamedTextColor.AQUA));
    }

    private void reset(Player p, State s) {
        if (s.raining != null) {
            p.resetPlayerWeather();
            s.raining = null;
        }
        removeDisc(s);
        s.snowing = false;
        s.snapshot = null;
        s.desired = s.stable = s.fog = FogChoice.NONE;
        s.pending = null;
        s.pendingTicks = 0;
        s.fadeBudget = 0;
        s.sky = null;
        if (service.fx() != null) service.fx().sky().clear(p);
        removeSpeed(p, s);
    }

    // Particles

    public void particles() {
        Settings st = service.settings();
        if (st.particleDensity <= 0) return;
        var random = ThreadLocalRandom.current();
        Set<Location> cells = new HashSet<>();
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s == null || s.snapshot == null || p.getGameMode() == GameMode.SPECTATOR) continue;
            Location l = p.getLocation();
            // A shared emitter for each occupied outdoor volume, regardless of group size.
            Location cell = new Location(l.getWorld(), l.getBlockX() >> 5, l.getBlockY() >> 4, l.getBlockZ() >> 5);
            if (s.fogOverride == null && s.snapshot.exposed() && !cells.add(cell)) continue;
            double x = l.getX(), y = l.getY(), z = l.getZ();
            if (s.fog.density() > 0.03 && st.fog.enabled()) {
                // Real fog is drawn by the client (SkyFx); profiles may add accent particles (ash, sand).
                Settings.FogProfile profile = st.fog.profiles().get(s.fog.profile());
                if (profile != null && profile.particle() != null) {
                    int count = (int) Math.round(profile.count() * s.fog.density() * st.particleDensity);
                    Vec ahead = new Vec(-Math.sin(Math.toRadians(l.getYaw())), Math.cos(Math.toRadians(l.getYaw()))).times(profile.spread() * 0.4);
                    if (count > 0 && s.fogOverride != null) profile.particle().spawn(p, x + ahead.x(), y + 1, z + ahead.z(), count,
                        profile.spread(), profile.height(), profile.spread(), 0);
                    else if (count > 0) profile.particle().shared(l.getWorld(), st.performance.viewDistance(), x, y + 2, z,
                        count, profile.spread(), profile.height(), profile.spread(), 0);
                }
            }
            Snapshot snap = s.snapshot;
            if (s.snowing && snap.exposed()) {
                int count = (int) Math.round(st.rain.snowCount() * st.particleDensity * Shapes.clamp01(snap.weather().precipitation() * 1.3));
                double range = st.performance.viewDistance();
                for (Player viewer : l.getWorld().getPlayers()) {
                    State other = states.get(viewer.getUniqueId());
                    if (other == null || other.snapshot == null || other.snapshot.aurora()
                            || viewer.getLocation().distanceSquared(l) > range * range) continue;
                    st.rain.snow().spawn(viewer, x, y + 6, z, count, st.rain.snowSpread(), 3, st.rain.snowSpread(), 0);
                }
            }
            double strength = snap.weather().windStrength();
            if (snap.exposed() && !snap.aurora()) {
                boolean rain = snap.conditions().contains(Conditions.RAIN);
                Particle accent = rain ? Particle.SPLASH : switch (snap.date().season().key()) {
                    case "spring" -> Particle.CHERRY_LEAVES;
                    case "summer" -> Particle.FIREFLY;
                    case "autumn" -> Particle.PALE_OAK_LEAVES;
                    case "winter" -> snap.felt() < 2 ? Particle.SNOWFLAKE : null;
                    default -> null;
                };
                boolean foliage = accent == Particle.CHERRY_LEAVES || accent == Particle.PALE_OAK_LEAVES;
                int count = (int)Math.round(st.particleDensity * (rain ? 14 * snap.weather().precipitation() : 1 + 3 * strength));
                if (accent != null && count > 0 && (!foliage || inLeafBiome(l.getBlock(), st.windFx.leafBiomes()))
                        && (accent != Particle.FIREFLY || snap.conditions().contains(Conditions.NIGHT)))
                    accent.builder().location(l.getWorld(), x, y + (rain ? 0.1 : 2), z).receivers(40, true)
                        .count(count).offset(5, rain ? 0.1 : 1.5, 5).speed(0.015).spawn();
            }
            if (st.windFx.particles() && snap.exposed() && strength >= st.windFx.particleMin()) {
                Vec dir = snap.weather().wind().times(1 / strength);
                double speed = st.windFx.speed() * Math.min(1.6, strength);
                for (int i = 0; i < Math.round(st.windFx.count() * st.particleDensity * Math.min(1.6, strength + 0.35)); i++) {
                    double px = x + random.nextDouble(-22, 22) - dir.x() * 6, pz = z + random.nextDouble(-22, 22) - dir.z() * 6;
                    st.windFx.particle().shared(l.getWorld(), st.performance.viewDistance(), px, y + random.nextDouble(0.2, 3.5), pz, 0, dir.x(), random.nextDouble(-0.05, 0.05), dir.z(), speed);
                }
                if (st.windFx.leaves() && inLeafBiome(p.getLocation().getBlock(), st.windFx.leafBiomes()))
                    st.windFx.leaf().shared(l.getWorld(), st.performance.viewDistance(), x, y + 4, z, (int)Math.ceil(st.windFx.leafCount() * st.particleDensity), 14, 3, 14, 0);
            }
        }
    }

    private static boolean inLeafBiome(Block block, List<String> words) {
        String key = block.getBiome().getKey().getKey();
        for (String w : words) if (key.contains(w)) return true;
        return false;
    }

    // Lifecycle

    public void clearAll() {
        if (service.fx() != null) service.fx().sky().clearAll(org.bukkit.Bukkit.getOnlinePlayers());
        for (Player p : org.bukkit.Bukkit.getOnlinePlayers()) {
            State s = states.get(p.getUniqueId());
            if (s != null) reset(p, s);
            p.resetPlayerWeather();
        }
        states.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        State s = states.remove(event.getPlayer().getUniqueId());
        if (s != null) {
            removeDisc(s);
            removeSpeed(event.getPlayer(), s);
        }
        if (service.fx() != null) service.fx().sky().forget(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        State s = states.get(event.getPlayer().getUniqueId());
        if (s != null) reset(event.getPlayer(), s);
    }
}
