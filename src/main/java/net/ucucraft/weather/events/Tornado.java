package net.ucucraft.weather.events;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;

import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.event.ActiveEvent;
import net.ucucraft.weather.event.EventManager;
import net.ucucraft.weather.event.EventType;
import net.ucucraft.weather.fx.Displays;
import net.ucucraft.weather.fx.PackBuilder;
import net.ucucraft.weather.integration.Claims;
import net.ucucraft.weather.model.Belt;
import net.ucucraft.weather.model.Vec;
import net.ucucraft.weather.model.WeatherSystem;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Vehicle;
import org.bukkit.util.Vector;
import org.joml.Vector3f;

/**
 * A funnel that drops out of a strong thunderstorm over land and travels with the storm. Exposed
 * people, animals, items and boats near it are pulled in, spun and thrown; plants, leaves and snow
 * are torn up as falling blocks, but never inside a claimed chunk. Shelter is safe: anything with a
 * roof over it is left alone.
 */
public final class Tornado extends ActiveEvent {
    public static final class Type extends EventType {
        final double area, minStorm, speed, wander, core, reach, height, lift, damage, blocksPerSecond, particles;
        final Set<Belt> belts = EnumSet.noneOf(Belt.class);
        final Set<Material> liftable = EnumSet.noneOf(Material.class);
        final boolean blocks;
        final int maxFalling;

        public Type(String key, ConfigurationSection c, Logger log) {
            super(key, c, log);
            area = Math.max(48, c.getDouble("radius", 160));
            minStorm = c.getDouble("min-storm", 0.5);
            speed = c.getDouble("speed", 4);
            wander = Math.toRadians(c.getDouble("wander", 25));
            core = Math.max(2, c.getDouble("core", 5));
            reach = Math.max(core, c.getDouble("reach", 16));
            height = Math.max(16, c.getDouble("height", 64));
            lift = c.getDouble("lift", 0.9);
            damage = Math.max(0, c.getDouble("damage", 2));
            particles = Math.clamp(c.getDouble("particles", 1), 0, 3);
            for (String b : c.getStringList("belts")) {
                try { belts.add(Belt.valueOf(b.toUpperCase(Locale.ROOT))); }
                catch (IllegalArgumentException e) { log.warning("tornado: unknown belt " + b); }
            }
            blocks = c.getBoolean("blocks.enabled", true);
            blocksPerSecond = Math.max(0, c.getDouble("blocks.per-second", 6));
            maxFalling = c.getInt("blocks.max-falling", 40);
            for (String name : c.getStringList("blocks.lift")) {
                if (name.startsWith("#")) {
                    var tag = switch (name.substring(1).toLowerCase(Locale.ROOT)) {
                        case "leaves" -> Tag.LEAVES;
                        case "flowers" -> Tag.FLOWERS;
                        case "small_flowers" -> Tag.SMALL_FLOWERS;
                        case "saplings" -> Tag.SAPLINGS;
                        case "crops" -> Tag.CROPS;
                        default -> null;
                    };
                    if (tag == null) log.warning("tornado: unknown block tag " + name);
                    else liftable.addAll(tag.getValues());
                } else {
                    Material m = Material.matchMaterial(name);
                    if (m == null || !m.isBlock()) log.warning("tornado: unknown block " + name);
                    else liftable.add(m);
                }
            }
        }

        @Override
        public double radius() {
            return area;
        }

        /** Under a strong storm over dry land of a permitted belt. */
        @Override
        public Target pickTarget(WeatherService service, WorldWeather world, RandomGenerator random) {
            var storms = new ArrayList<WeatherSystem>();
            for (WeatherSystem s : world.atmosphere.systems())
                if ((s.type.key().equals("thunderstorm") || s.type.cyclone()) && s.strength() >= minStorm) storms.add(s);
            for (int i = 0; i < 12 && !storms.isEmpty(); i++) {
                WeatherSystem s = storms.get(random.nextInt(storms.size()));
                double angle = random.nextDouble() * Math.PI * 2, r = s.radius * (s.type.cyclone() ? .2 + .15 * random.nextDouble() : .5 * random.nextDouble());
                int x = (int) Math.floor(s.x + Math.cos(angle) * r), z = (int) Math.floor(s.z + Math.sin(angle) * r);
                var local = service.climate().at(world.world, x, world.world.getSeaLevel(), z);
                if (local.openSea() || (!belts.isEmpty() && !belts.contains(local.belt()))) continue;
                return new Target(new Location(world.world, x + .5, Math.max(local.surfaceY(), world.world.getSeaLevel()) + 1, z + .5));
            }
            return null;
        }

        @Override
        public boolean suitableAt(WeatherService service, WorldWeather world, Location at) {
            var local = service.climate().at(world.world, at.getBlockX(), at.getBlockY(), at.getBlockZ());
            return !local.openSea() && (belts.isEmpty() || belts.contains(local.belt()));
        }

        @Override
        public ActiveEvent create(WeatherService service, WorldWeather world, Target target, long durationTicks) {
            return new Tornado(this, service, world, target.center(), durationTicks);
        }
    }

    private final Type type;
    private final RandomGenerator random = RandomGenerator.getDefault();
    private final double heading0 = random.nextDouble() * Math.PI * 2;
    private final List<FallingBlock> debris = new ArrayList<>();
    /** Slices of the funnel from the ground up, for players with the pack. */
    private final List<ItemDisplay> funnel = new ArrayList<>();
    private final Set<UUID> shownTo = new HashSet<>();
    private double blockBudget, spin;

    Tornado(Type type, WeatherService service, WorldWeather weather, Location center, long durationTicks) {
        super(type, service, weather, center, type.area, durationTicks);
        this.type = type;
    }

    /** Strength of the funnel now: it forms, holds, then ropes out. */
    private double power() {
        return envelope();
    }

    @Override
    public boolean covers(double x, double z) {
        return Math.hypot(x - center.getX(), z - center.getZ()) <= type.area;
    }

    @Override
    protected void update(int ticks) {
        double dt = ticks / 20.0, power = power();
        move(dt);
        if (!world.isChunkLoaded(center.getBlockX() >> 4, center.getBlockZ() >> 4)) return;
        int ground = world.getHighestBlockYAt(center.getBlockX(), center.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
        center.setY(ground + 1);
        spin += dt * 6;
        draw(power);
        funnel(power);
        pull(power, dt);
        if (type.blocks && power > .3) tear(power, dt);
        debris.removeIf(f -> !f.isValid());
    }

    /** Ride the storm's wind, drifting a little either way. */
    private void move(double dt) {
        Vec w = weather.atmosphere.prevailing(center.getX(), center.getZ(), weather.seconds);
        double len = w.length(), heading = len < 1e-6 ? heading0 : Math.atan2(w.z(), w.x());
        heading += Math.sin(age / 400.0 + heading0) * type.wander;
        double step = type.speed * dt * service.settings().timescale;
        center.add(Math.cos(heading) * step, 0, Math.sin(heading) * step);
    }

    private static final Particle.DustOptions DARK = new Particle.DustOptions(org.bukkit.Color.fromRGB(0x3E4147), 4),
        PALE = new Particle.DustOptions(org.bukkit.Color.fromRGB(0x767C84), 4);

    /** A dark rotating cone, wide at the cloud base, with a skirt of dust and debris on the ground. */
    private void draw(double power) {
        double density = type.particles * service.settings().particleDensity * power;
        if (density <= 0 || age % 2 != 0) return;
        int rings = (int) Math.round(30 * Math.min(density, 2));
        for (Player p : world.getPlayers()) {
            Location eye = p.getLocation();
            if (eye.distanceSquared(center) > 300 * 300) continue;
            for (int i = 0; i < rings; i++) {
                double h = type.height * (i + random.nextDouble()) / rings, r = width(h);
                double a = spin * (1.4 - h / type.height) + random.nextDouble() * Math.PI * 2;
                Location at = center.clone().add(Math.cos(a) * r, h, Math.sin(a) * r);
                // Forced: the client shows other particles only within 32 blocks.
                p.spawnParticle(Particle.DUST, at, 1, 0.4, 0.4, 0.4, 0, h < type.height * .7 ? DARK : PALE, true);
                if (i % 2 == 0) p.spawnParticle(Particle.CAMPFIRE_COSY_SMOKE, at, 0, -Math.sin(a) * .2, .05, Math.cos(a) * .2, 1, null, true);
            }
            BlockData dust = center.clone().add(0, -1, 0).getBlock().getBlockData();
            if (!dust.getMaterial().isAir())
                p.spawnParticle(Particle.BLOCK, center.clone().add(0, .5, 0), (int) (16 * Math.min(density, 2)), type.core, .6, type.core, 0.2, dust, true);
        }
    }

    private double width(double h) {
        return type.core * (0.35 + 1.6 * Math.pow(h / type.height, 1.6));
    }

    /** The funnel itself: turning slices that face the viewer, stacked into a cone that sways as it travels. */
    private void funnel(double power) {
        var fx = fx();
        if (fx == null) return;
        // Slices are lost when a player leaves their chunk behind and it unloads.
        if (!funnel.isEmpty() && funnel.stream().anyMatch(d -> !d.isValid())) clearFunnel();
        if (funnel.isEmpty()) {
            for (int i = 0; i < SLICES; i++) {
                ItemDisplay d = fx.displays().model(center, PackBuilder.FUNNEL);
                d.setBillboard(Display.Billboard.VERTICAL);
                d.setBrightness(new Display.Brightness(0, 12));
                d.setViewRange(8);
                d.setTeleportDuration(EventManager.TICK);
                shape(d, i, 0, 0);
                funnel.add(d);
            }
        }
        for (Player p : world.getPlayers()) {
            boolean wants = pack(p) && p.getLocation().distanceSquared(center) < 400 * 400;
            if (wants && shownTo.add(p.getUniqueId())) funnel.forEach(d -> fx.displays().show(d, p));
            else if (!wants && shownTo.remove(p.getUniqueId())) funnel.forEach(d -> fx.displays().hide(d, p));
        }
        Location at = center.clone();
        at.setRotation(0, 0);
        for (int i = 0; i < SLICES; i++) {
            funnel.get(i).teleport(at);
            shape(funnel.get(i), i, power, 10);
        }
    }

    private static final int SLICES = 22;

    /** Forming, the funnel reaches down from the cloud; at full power it touches the ground. */
    private void shape(ItemDisplay d, int i, double power, int ticks) {
        double slice = type.height / SLICES, h = (i + .5) * slice, grown = Math.clamp(power * 1.6 - (1 - h / type.height) * .6, 0, 1);
        double sway = h / type.height * 5, t = age / 20.0;
        Displays.transform(d, new Vector3f((float) (Math.sin(t * .5 + h * .06) * sway), (float) h, (float) (Math.cos(t * .4 + h * .05) * sway + i * .02)),
            0, 0, new Vector3f((float) (width(h) * 2.6 * grown / 3), (float) (slice * 2.4 * Math.max(.01, grown) / 3), 1), ticks);
    }

    private void clearFunnel() {
        if (fx() != null) funnel.forEach(fx().displays()::remove);
        funnel.clear();
        shownTo.clear();
    }

    /** Swirl, pull inward and lift what stands outside within reach. */
    private void pull(double power, double dt) {
        boolean hurt = age % 20 < Math.max(1, (int) (dt * 20));
        for (Entity e : world.getNearbyEntities(center, type.reach, type.height, type.reach)) {
            if (e instanceof Player p && (p.getGameMode() == GameMode.SPECTATOR || p.getGameMode() == GameMode.CREATIVE || p.isFlying())) continue;
            if (!(e instanceof LivingEntity || e instanceof Item || e instanceof Vehicle || e instanceof FallingBlock)) continue;
            Location l = e.getLocation();
            if (l.getBlockY() < world.getHighestBlockYAt(l.getBlockX(), l.getBlockZ(), HeightMap.MOTION_BLOCKING_NO_LEAVES)) continue;
            double dx = l.getX() - center.getX(), dz = l.getZ() - center.getZ(), d = Math.max(.5, Math.hypot(dx, dz));
            if (d > type.reach) continue;
            double near = (1 - d / type.reach) * power;
            if (e instanceof Player p && p.isSneaking()) near *= 0.4;
            Vector swirl = new Vector(-dz / d, 0, dx / d).multiply(0.55 * near);
            Vector inward = new Vector(-dx / d, 0, -dz / d).multiply(0.35 * near);
            double up = l.getY() - center.getY() < type.height * .5 ? type.lift * near * (d < type.core * 1.5 ? 1 : .35) : -0.05;
            Vector v = e.getVelocity().multiply(0.6).add(swirl).add(inward).add(new Vector(0, up * 0.5, 0));
            if (v.lengthSquared() > 4) v.normalize().multiply(2);
            e.setVelocity(v);
            e.setFallDistance(0);
            if (hurt && d < type.core * 1.2 && type.damage > 0 && e instanceof LivingEntity living)
                living.damage(type.damage * power);
        }
    }

    /** Pull loose plants, leaves and snow off the ground near the funnel and fling them. */
    private void tear(double power, double dt) {
        blockBudget += type.blocksPerSecond * power * dt;
        int tries = 0;
        while (blockBudget >= 1 && debris.size() < type.maxFalling && tries++ < 24) {
            double a = random.nextDouble() * Math.PI * 2, r = Math.sqrt(random.nextDouble()) * type.core * 1.6;
            int x = (int) Math.floor(center.getX() + Math.cos(a) * r), z = (int) Math.floor(center.getZ() + Math.sin(a) * r);
            if (!world.isChunkLoaded(x >> 4, z >> 4)) continue;
            Block top = world.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING);
            Block above = top.getRelative(0, 1, 0);
            Block pick = type.liftable.contains(above.getType()) ? above : type.liftable.contains(top.getType()) ? top : null;
            if (pick == null || Claims.claimed(pick.getLocation())) continue;
            blockBudget -= 1;
            BlockData data = pick.getBlockData();
            pick.setType(Material.AIR, false);
            FallingBlock f = world.spawn(pick.getLocation().add(.5, .2, .5), FallingBlock.class, b -> {
                b.setBlockData(data);
                b.setDropItem(false);
                b.setHurtEntities(false);
                b.setCancelDrop(true);
            });
            double dx = x - center.getX(), dz = z - center.getZ(), d = Math.max(.5, Math.hypot(dx, dz));
            f.setVelocity(new Vector(-dz / d * .6 + dx / d * .2, .8 + random.nextDouble() * .6, dx / d * .6 + dz / d * .2));
            debris.add(f);
        }
        if (blockBudget > 4) blockBudget = 4;
    }

    @Override
    protected Location soundSource(Player p) {
        return center;
    }

    @Override
    public Vec wind(double x, double z) {
        double dx = x - center.getX(), dz = z - center.getZ(), d = Math.hypot(dx, dz);
        double reach = type.reach * 3;
        if (d > reach || d < 1e-3) return null;
        double s = (1 - d / reach) * 1.6 * power();
        return new Vec(-dz / d * s, dx / d * s);
    }

    @Override
    public void mapInfo(Map<String, Object> out) {
        out.put("core", type.core);
        out.put("reach", type.reach);
        Vec w = weather.atmosphere.prevailing(center.getX(), center.getZ(), weather.seconds);
        out.put("heading", new double[]{w.x(), w.z()});
    }

    @Override
    public void end() {
        super.end();
        clearFunnel();
        debris.clear();
    }
}
