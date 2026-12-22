package net.ucucraft.weather.events;

import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.event.ActiveEvent;
import net.ucucraft.weather.event.CelestialType;
import net.ucucraft.weather.event.EventManager;
import net.ucucraft.weather.event.EventType;
import net.ucucraft.weather.model.Shapes;
import net.ucucraft.weather.util.Specs;
import net.ucucraft.weather.util.Specs.SoundSpec;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Transformation;
import org.bukkit.util.Vector;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * World-wide, night only: it starts after dusk with time left and fades out by dawn. Glowing
 * meteors (a magma core in a fiery glass shell) cross every player's sky trailing sparks seen by
 * nearby observers. Now and then a big one falls near a player: a long smoking trail and a sonic
 * boom, then a blast, a shockwave, flying debris and a crater with a meteorite of real rock and its
 * loot. A rare great meteor hits harder and sets the crater alight. Meteors that hit the sea burst
 * into steam instead.
 */
public final class MeteorShower extends ActiveEvent {
    record Loot(Material material, int min, int max, double weight) {}

    public static final class Type extends EventType {
        final double streaksPerSecond, impactChancePerMinute, damage, bigChance, streakSize, impactSize;
        final float explosionPower, bigExplosionPower;
        final double[] impactDistance;
        final List<Loot> loot = new ArrayList<>();
        final boolean meteorite;
        final List<Loot> rock = new ArrayList<>();
        final Material core;
        final SoundSpec whoosh, impact, boom;

        public Type(String key, ConfigurationSection c, Logger log) {
            super(key, c, log);
            streaksPerSecond = Math.max(0, c.getDouble("streaks-per-second", 1.5));
            streakSize = Math.clamp(c.getDouble("streak-size", 2.0), 0.5, 6);
            impactChancePerMinute = Shapes.clamp01(c.getDouble("impacts.chance-per-minute", 0.3));
            impactDistance = Specs.range(c.get("impacts.distance"), 40);
            impactSize = Math.clamp(c.getDouble("impacts.size", 4.5), 1, 12);
            explosionPower = (float) Math.clamp(c.getDouble("impacts.explosion-power", 4), 0, 8);
            bigChance = Shapes.clamp01(c.getDouble("impacts.big-chance", 0.15));
            bigExplosionPower = (float) Math.clamp(c.getDouble("impacts.big-explosion-power", 6), 0, 10);
            damage = c.getDouble("impacts.damage", 0);
            loot(c.getMapList("impacts.loot"), loot, "impacts.loot", log);
            meteorite = c.getBoolean("impacts.meteorite.enabled", true);
            Material coreMaterial = Material.matchMaterial(c.getString("impacts.meteorite.core", "MAGMA_BLOCK"));
            core = coreMaterial != null && coreMaterial.isBlock() ? coreMaterial : Material.MAGMA_BLOCK;
            loot(c.getMapList("impacts.meteorite.rock"), rock, "impacts.meteorite.rock", log);
            rock.removeIf(r -> !r.material().isBlock());
            if (rock.isEmpty()) rock.add(new Loot(Material.BLACKSTONE, 1, 1, 1));
            whoosh = sound("whoosh", log);
            impact = sound("impact", log);
            boom = sound("boom", log);
        }

        private void loot(List<Map<?, ?>> list, List<Loot> out, String path, Logger log) {
            for (Map<?, ?> m : list) {
                Material mat = Material.matchMaterial(String.valueOf(m.get("material")));
                if (mat == null || !(mat.isItem() || mat.isBlock())) {
                    log.warning("events." + key + "." + path + ": unknown material " + m.get("material"));
                    continue;
                }
                double[] amount = Specs.range(m.get("amount"), 1);
                double weight = m.get("weight") instanceof Number n ? n.doubleValue() : 1;
                if (weight > 0) out.add(new Loot(mat, (int) amount[0], (int) amount[1], weight));
            }
        }

        static long time(WorldWeather w) {
            return CelestialType.timeOfDay(w);
        }

        /** Night, as for the aurora: 13000–22500 ticks. */
        static boolean night(WorldWeather w) {
            return Aurora.Type.night(w);
        }

        /** Natural and forced starts need some night left: 13000–20000 ticks. */
        static boolean startable(WorldWeather w) {
            long t = time(w);
            return t >= 13_000 && t < 20_000;
        }

        @Override
        public Target pickTarget(WeatherService service, WorldWeather world, RandomGenerator random) {
            return startable(world) ? new Target(null) : null;
        }

        @Override
        public boolean suitableAt(WeatherService service, WorldWeather world, Location at) {
            return night(world);
        }

        @Override
        public Target forcedTarget(WeatherService service, WorldWeather world, Location at) {
            return startable(world) ? new Target(null) : null;
        }

        /** Never runs into the day: the configured length, cut short at dawn. */
        @Override
        public long durationMillis(WorldWeather world, RandomGenerator random) {
            long left = Math.max(EventManager.TICK, 22_400 - time(world)) * 50;
            return Math.min(left, super.durationMillis(world, random));
        }

        @Override
        public ActiveEvent create(WeatherService service, WorldWeather world, Target target, long durationTicks) {
            return new MeteorShower(this, service, world, durationTicks);
        }
    }

    /** A meteor in flight: start and end points and the ticks between; displays follow it on the client. */
    private static final class Flight {
        final Location from, to;
        Location last;
        final long born;
        final int ticks;
        final List<Player> viewers;
        final List<BlockDisplay> heads;
        final boolean impact, big;
        boolean boomed;

        Flight(Location from, Location to, long born, int ticks, List<Player> viewers, List<BlockDisplay> heads, boolean impact, boolean big) {
            this.from = from;
            this.last = from;
            this.to = to;
            this.born = born;
            this.ticks = ticks;
            this.viewers = viewers;
            this.heads = heads;
            this.impact = impact;
            this.big = big;
        }

        Location at(long age) {
            double t = Math.clamp((age - born) / (double) ticks, 0, 1);
            return from.clone().add(to.clone().subtract(from).toVector().multiply(t));
        }
    }

    private final Type type;
    private final List<Flight> flights = new ArrayList<>();
    private final List<BlockDisplay> remains = new ArrayList<>();
    private double streakDebt;

    MeteorShower(Type type, WeatherService service, WorldWeather weather, long durationTicks) {
        super(type, service, weather, null, 0, durationTicks);
        this.type = type;
    }

    @Override public boolean finished() {
        return super.finished() || !Type.night(weather);
    }

    /** 0..1: the shower thins out toward dawn. */
    private double strength() {
        long t = Type.time(weather);
        return envelope() * Shapes.smoothstep(12_800, 13_400, t) * (1 - Shapes.smoothstep(21_600, 22_400, t));
    }

    @Override public double mapStrength() {
        return strength();
    }

    @Override
    public net.ucucraft.weather.world.FogChoice fog(double x, double z) {
        return eventFog(strength());
    }

    @Override
    protected void update(int ticks) {
        var random = ThreadLocalRandom.current();
        double k = strength();
        streakDebt += type.streaksPerSecond * ticks / 20.0 * k;
        int streaks = (int) streakDebt;
        streakDebt -= streaks;
        double impact = type.impactChancePerMinute * ticks / 1200.0 * k;
        List<Location> anchors = new ArrayList<>();
        for (Player p : world.getPlayers()) {
            Location l = p.getLocation();
            if (anchors.stream().anyMatch(a -> a.distanceSquared(l) < 192 * 192)) continue;
            anchors.add(l);
            var viewers = world.getPlayers().stream().filter(v -> v.getLocation().distanceSquared(l) < 400 * 400)
                .map(v -> (Player) v).toList();
            for (int i = 0; i < streaks; i++) {
                double a = random.nextDouble(Math.PI * 2), r = random.nextDouble(85, 160), heading = random.nextDouble(Math.PI * 2);
                Location from = l.clone().add(Math.cos(a) * r, random.nextDouble(135, 195) + Math.max(0, world.getSeaLevel() - l.getY()), Math.sin(a) * r);
                double len = random.nextDouble(85, 150);
                Location to = from.clone().add(Math.cos(heading) * len, -len * random.nextDouble(0.25, 0.5), Math.sin(heading) * len);
                float size = (float) (type.streakSize * random.nextDouble(0.7, 1.3));
                launch(from, to, random.nextInt(24, 38), viewers, size, false, false);
            }
            if (random.nextDouble() < impact) impact(p, random);
        }
        trails();
    }

    private void launch(Location from, Location to, int flightTicks, List<Player> viewers, float size, boolean impact, boolean big) {
        var heads = new ArrayList<BlockDisplay>();
        var fx = fx();
        if (fx != null && world.isChunkLoaded(viewers.getFirst().getLocation().getBlockX() >> 4, viewers.getFirst().getLocation().getBlockZ() >> 4)) {
            // The displays stay near the viewer (so they are tracked); their translation puts the meteor in the sky.
            Location anchor = impact ? to.clone() : viewers.getFirst().getLocation().clone();
            anchor.setYaw(0);
            anchor.setPitch(0);
            Vector start = from.toVector().subtract(anchor.toVector()), end = to.toVector().subtract(anchor.toVector());
            // A tumbling magma core inside a larger fiery glass shell.
            heads.add(head(fx, anchor, Material.MAGMA_BLOCK, start, end, size, flightTicks, viewers, 0x8A1F00));
            heads.add(head(fx, anchor, big ? Material.RED_STAINED_GLASS : Material.ORANGE_STAINED_GLASS, start, end, size * 1.55f,
                flightTicks, viewers, 0xFFB347));
        }
        flights.add(new Flight(from, to, age, flightTicks + 2, viewers, heads, impact, big));
        for (Player p : viewers) sound(type.whoosh, p, from);
    }

    private BlockDisplay head(net.ucucraft.weather.fx.Fx fx, Location anchor, Material block, Vector start, Vector end, float size,
                              int flightTicks, List<Player> viewers, int glow) {
        BlockDisplay d = fx.displays().block(anchor, block.createBlockData());
        d.setTransformation(centred(start, size, tumble(0)));
        d.setViewRange(12f);
        d.setGlowing(true);
        d.setGlowColorOverride(Color.fromRGB(glow));
        fx.displays().show(d, viewers);
        // The client turns a display evenly but moves its corner in a straight line, so one long step would swing
        // the block off its path. Short steps keep the middle on it.
        Bukkit.getScheduler().runTaskTimer(fx.plugin(), new java.util.function.Consumer<>() {
            int flown;

            @Override public void accept(org.bukkit.scheduler.BukkitTask task) {
                if (!d.isValid() || flown >= flightTicks) {
                    task.cancel();
                    return;
                }
                int step = Math.min(TUMBLE_STEP, flightTicks - flown);
                flown += step;
                double part = flown / (double) flightTicks;
                d.setInterpolationDelay(0);
                d.setInterpolationDuration(step);
                d.setTransformation(centred(start.clone().multiply(1 - part).add(end.clone().multiply(part)),
                    size * (1 - 0.25f * (float) part), tumble(part)));
            }
        }, 2, TUMBLE_STEP);
        return d;
    }

    private static final int TUMBLE_STEP = 4;

    private static Quaternionf tumble(double part) {
        return new Quaternionf().rotateXYZ((float) (2.6 * part), (float) (1.4 * part), (float) (0.7 * part));
    }

    /** A turned block of this size with its middle on the given point. A display turns about its corner. */
    static Transformation centred(Vector middle, float size, Quaternionf turn) {
        var corner = turn.transform(new Vector3f(size / 2)).negate().add((float) middle.getX(), (float) middle.getY(), (float) middle.getZ());
        return new Transformation(corner, turn, new Vector3f(size), new Quaternionf());
    }

    /** Sparks and smoke along the path flown since the last update; landed or finished meteors are removed. */
    private void trails() {
        for (var it = flights.iterator(); it.hasNext(); ) {
            Flight f = it.next();
            Location at = f.at(age);
            Location hit = f.impact ? contact(f.last, at) : null;
            Location prev = f.last;
            f.last = at;
            if (hit != null) at = hit;
            Vector path = at.toVector().subtract(prev.toVector());
            int steps = Math.clamp((int) Math.ceil(path.length() / 1.6), 1, 14);
            for (Player p : f.viewers) {
                if (!p.isOnline() || p.getWorld() != world) continue;
                for (int j = 0; j < steps; j++) {
                    Location spark = prev.clone().add(path.clone().multiply((j + 1) / (double) steps));
                    p.spawnParticle(Particle.FIREWORK, spark, 1, 0.2, 0.2, 0.2, 0.01, null, true);
                    if (j % 2 == 0) p.spawnParticle(Particle.FLAME, spark, f.impact ? 3 : 1, 0.25, 0.25, 0.25, 0.01, null, true);
                    if (f.impact) {
                        p.spawnParticle(Particle.CAMPFIRE_SIGNAL_SMOKE, spark, 1, 0.3, 0.3, 0.3, 0.01, null, true);
                        if (j % 3 == 0) p.spawnParticle(Particle.LAVA, spark, 1, 0.3, 0.3, 0.3, 0, null, true);
                    }
                }
                p.spawnParticle(Particle.FLAME, at, f.impact ? (f.big ? 24 : 14) : 4, 0.4, 0.4, 0.4, 0.03, null, true);
            }
            // The sonic boom arrives before the meteor does.
            if (f.impact && !f.boomed && age - f.born > f.ticks * 0.6) {
                f.boomed = true;
                for (Player p : f.viewers) if (p.isOnline() && p.getWorld() == world) sound(type.boom, p, at);
            }
            if (hit == null && age - f.born < f.ticks) continue;
            it.remove();
            if (fx() != null) f.heads.forEach(fx().displays()::remove);
            if (f.impact) land(at, f.big);
        }
    }

    private Location contact(Location from, Location to) {
        Vector delta = to.toVector().subtract(from.toVector());
        int steps = Math.max(1, (int)Math.ceil(delta.length() * 2));
        Vector step = delta.multiply(1.0 / steps);
        Location point = from.clone();
        for (int i = 0; i < steps; i++) {
            point.add(step);
            if (point.getY() < world.getMinHeight() || point.getY() >= world.getMaxHeight()
                    || !world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)) continue;
            if (!point.getBlock().isPassable() || point.getBlock().isLiquid()) return point;
        }
        return null;
    }

    private void impact(Player p, ThreadLocalRandom random) {
        double a = random.nextDouble(Math.PI * 2), d = Shapes.pick(random, type.impactDistance);
        int x = p.getLocation().getBlockX() + (int) Math.round(Math.cos(a) * d);
        int z = p.getLocation().getBlockZ() + (int) Math.round(Math.sin(a) * d);
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return;
        Block ground = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
        Location at = ground.getLocation().add(0.5, 1, 0.5);
        boolean big = random.nextDouble() < type.bigChance;
        double h = random.nextDouble(-1, 1), height = big ? 230 : 190;
        Location from = at.clone().add(h * 110, height, (1 - Math.abs(h)) * 110);
        var viewers = world.getPlayers().stream().filter(v -> v.getLocation().distanceSquared(at) < 480 * 480).map(v -> (Player) v).toList();
        float size = (float) (type.impactSize * (big ? 1.6 : 1));
        if (!viewers.isEmpty()) launch(from, at, big ? 70 : 56, viewers, size, true, big);
    }

    private void land(Location at, boolean big) {
        if (!world.isChunkLoaded(at.getBlockX() >> 4, at.getBlockZ() >> 4)) return;
        Block block = at.getBlock();
        if (block.isLiquid() || block.getRelative(0, 1, 0).isLiquid()) {
            splash(at, big);
            return;
        }
        float power = big ? type.bigExplosionPower : type.explosionPower;
        if (!impactBlast(at, power, big)) return;
        var random = ThreadLocalRandom.current();
        world.spawnParticle(Particle.EXPLOSION_EMITTER, at, big ? 3 : 1, 1, 0.5, 1, 0, null, true);
        world.spawnParticle(Particle.LAVA, at, big ? 60 : 30, 1.5, 0.8, 1.5, 0, null, true);
        world.spawnParticle(Particle.LARGE_SMOKE, at, big ? 90 : 50, 2, 2.5, 2, 0.06, null, true);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at, big ? 40 : 20, 1.8, 1, 1.8, 0.03, null, true);
        world.spawnParticle(Particle.FLASH, at, 1, 0, 0, 0, 0, Color.WHITE, true);
        world.spawnParticle(Particle.BLOCK, at, big ? 120 : 70, 2, 1.5, 2, 0.4, Material.BLACKSTONE.createBlockData(), true);
        shockwave(at, big ? 18 : 12);
        quake(at, big);
        double reach = big ? 9 : 6;
        for (Entity e : world.getNearbyEntities(at, reach, reach * 0.66, reach)) {
            if (!(e instanceof LivingEntity le)) continue;
            Vector push = e.getLocation().toVector().subtract(at.toVector()).setY(0);
            double dist = Math.max(1, push.length());
            e.setVelocity(e.getVelocity().add(push.multiply((big ? 5.2 : 3.6) / (dist * dist)).setY(big ? 0.6 : 0.4)));
            if (type.damage > 0 && dist < (big ? 4.5 : 3)) le.damage(type.damage * (big ? 1.5 : 1));
        }
        int top = world.getHighestBlockYAt(at.getBlockX(), at.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Location floor = new Location(world, at.getBlockX() + 0.5, top + 1, at.getBlockZ() + 0.5);
        // A blast that left the ground standing hit protected land (or nothing): leave it alone.
        boolean carved = power > 0 && at.getBlock().isEmpty();
        if (type.meteorite && carved) meteorite(world.getBlockAt(at.getBlockX(), top, at.getBlockZ()), big, random);
        else if (fx() != null) smoulder(floor);
        if (!type.loot.isEmpty()) {
            for (int n = big ? 2 : 1; n > 0; n--) {
                Loot pick = pick(type.loot, random);
                int amount = pick.max() > pick.min() ? random.nextInt(pick.min(), pick.max() + 1) : pick.min();
                if (amount > 0) world.dropItemNaturally(floor.clone().add(0, 1, 0), new ItemStack(pick.material(), amount));
            }
        }
        for (int n = big ? 2 : 1; n > 0; n--)
            net.ucucraft.weather.player.Gear.eventDrop("meteoric-iron", "meteoric_iron", floor.clone().add(0, 1, 0));
    }

    /**
     * The meteorite: a glowing core set into the crater floor in a lump of rock. Rock replaces
     * natural ground below the core and only air or plants above it, and never floats.
     */
    private void meteorite(Block base, boolean big, ThreadLocalRandom random) {
        if (!embeddable(base)) return;
        base.setType(type.core, false);
        int r = big ? 2 : 1;
        for (int dx = -r; dx <= r; dx++)
            for (int dy = -1; dy <= r; dy++)
                for (int dz = -r; dz <= r; dz++) {
                    if (dx == 0 && dy == 0 && dz == 0) continue;
                    double dist = Math.sqrt(dx * dx + dy * dy * 1.4 + dz * dz);
                    if (dist > r + 0.35 || random.nextDouble() < 0.2 + 0.25 * dist / (r + 0.35)) continue;
                    Block b = base.getRelative(dx, dy, dz);
                    if (dy <= 0 ? !embeddable(b) : !b.isPassable() || b.isLiquid()) continue;
                    Block below = b.getRelative(0, -1, 0);
                    if (dy > 0 && below.isPassable()) continue;                  // nothing floating
                    b.setType(pick(type.rock, random).material(), false);
                }
    }

    private static boolean embeddable(Block b) {
        Material m = b.getType();
        float hardness = m.getHardness();
        return m.isSolid() && hardness >= 0 && hardness < 20 && !(b.getState(false) instanceof TileState);
    }

    /** Without real rock: a smouldering lump for a minute (a display: no block is placed). */
    private void smoulder(Location at) {
        BlockDisplay rock = fx().displays().block(at.clone(), Material.MAGMA_BLOCK.createBlockData());
        rock.setTransformation(centred(new Vector(0, 0.2, 0), 1.2f, new Quaternionf().rotateXYZ(0.3f, 0.7f, 0.2f)));
        rock.setVisibleByDefault(true);
        remains.add(rock);
        Bukkit.getScheduler().runTaskLater(fx().plugin(), () -> {
            remains.remove(rock);
            fx().displays().remove(rock);
        }, 1200);
    }

    /** A ring of dust running out from the blast over a few ticks. */
    private void shockwave(Location at, double radius) {
        if (fx() == null) return;
        for (int step = 1; step <= 6; step++) {
            double r = radius * step / 6;
            int points = (int) Math.max(16, r * 5);
            Bukkit.getScheduler().runTaskLater(fx().plugin(), () -> {
                for (int i = 0; i < points; i++) {
                    double a = 2 * Math.PI * i / points;
                    Location p = at.clone().add(Math.cos(a) * r, 0.3, Math.sin(a) * r);
                    world.spawnParticle(Particle.CLOUD, p, 1, 0.1, 0.05, 0.1, 0.02, null, true);
                    if (i % 3 == 0) world.spawnParticle(Particle.DUST_PLUME, p, 1, 0.1, 0.05, 0.1, 0.01, null, true);
                }
            }, step * 2L);
        }
    }

    /** The impact sound for everyone in earshot and a jolt for those close by. */
    private void quake(Location at, boolean big) {
        for (Player p : world.getPlayers()) {
            double d2 = p.getLocation().distanceSquared(at);
            if (d2 >= 720 * 720) continue;
            sound(type.impact, p, at);
            if (d2 < (big ? 80 * 80 : 56 * 56)) {
                p.sendHurtAnimation(0);
                if (big && fx() != null) Bukkit.getScheduler().runTaskLater(fx().plugin(), () -> p.sendHurtAnimation(180), 4);
            }
        }
    }

    /** A meteor hitting water: spray and a column of steam, no crater and no loot. */
    private void splash(Location at, boolean big) {
        Location surface = at.clone();
        while (surface.getBlock().isLiquid() && surface.getY() < world.getMaxHeight() - 1) surface.add(0, 1, 0);
        world.spawnParticle(Particle.SPLASH, surface, big ? 400 : 220, 2.5, 1.5, 2.5, 0.5, null, true);
        world.spawnParticle(Particle.CLOUD, surface, big ? 160 : 90, 2, 4, 2, 0.08, null, true);
        world.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, surface, big ? 60 : 30, 1.5, 3, 1.5, 0.05, null, true);
        world.spawnParticle(Particle.FLASH, surface, 1, 0, 0, 0, 0, Color.WHITE, true);
        world.spawnParticle(Particle.BUBBLE_COLUMN_UP, at, 120, 2, 2, 2, 0.3, 1f, true);
        shockwave(surface, big ? 16 : 10);
        quake(surface, big);
        world.playSound(surface, org.bukkit.Sound.BLOCK_FIRE_EXTINGUISH, 4f, 0.5f);
        world.playSound(surface, org.bukkit.Sound.ENTITY_GENERIC_SPLASH, 4f, 0.6f);
        for (Entity e : world.getNearbyEntities(surface, 8, 5, 8)) {
            Vector push = e.getLocation().toVector().subtract(surface.toVector()).setY(0);
            double dist = Math.max(1, push.length());
            e.setVelocity(e.getVelocity().add(push.multiply(2.4 / (dist * dist)).setY(0.5)));
        }
    }

    private static Loot pick(List<Loot> list, ThreadLocalRandom random) {
        double total = list.stream().mapToDouble(Loot::weight).sum(), r = random.nextDouble(total);
        for (Loot l : list) if ((r -= l.weight()) < 0) return l;
        return list.getLast();
    }

    @Override
    protected Location soundSource(Player p) {
        return null;
    }

    @Override
    public void end() {
        super.end();
        if (fx() != null) {
            for (Flight f : flights) f.heads.forEach(fx().displays()::remove);
            remains.forEach(fx().displays()::remove);
        }
        flights.clear();
        remains.clear();
    }
}
