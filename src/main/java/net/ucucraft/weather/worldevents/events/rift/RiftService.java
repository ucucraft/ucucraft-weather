package net.ucucraft.weather.worldevents.events.rift;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.random.RandomGenerator;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.title.Title;
import net.ucucraft.weather.worldevents.event.EventTrigger;
import net.ucucraft.weather.worldevents.event.StopReason;
import net.ucucraft.weather.worldevents.event.WorldEvent;
import net.ucucraft.weather.worldevents.events.endstone.region.ChunkCoord;
import net.ucucraft.weather.worldevents.events.endstone.region.CountriesClaims;
import net.ucucraft.weather.worldevents.lang.LangManager;
import net.ucucraft.weather.worldevents.lang.Msg;
import net.ucucraft.weather.worldevents.util.Durations;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.PortalType;
import org.bukkit.Sound;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.TileState;
import org.bukkit.block.data.BlockData;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockFromToEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.EntityPortalEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerPortalEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent.TeleportCause;
import org.bukkit.event.world.PortalCreateEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/**
 * Keeps the Nether shut except through the rift. Players cannot light or use Nether portals of
 * their own; a {@code nether-rift} event tears a rift open in the wilderness and a matching one in
 * the Nether, and whoever is still in the Nether when it closes dies. The blocks it replaces are
 * saved to {@code world-events/rift.yml} and put back when it closes, or on the next start after a
 * crash.
 */
public final class RiftService implements Listener {

    /** Players with this keep their life when the rift closes on them. */
    public static final String BYPASS = "ucucraft.worldevents.rift.bypass";

    private static final long TRAVEL_COOLDOWN_MS = 3000;
    private static final long NOTICE_COOLDOWN_MS = 5000;

    private final JavaPlugin plugin;
    private final File file;
    private final LangManager lang;
    private final RandomGenerator random;

    /** The rule set from config, even when the event is disabled; {@code null} without a nether-rift entry. */
    private RiftSettings rules;
    private Plan plan;
    private Run run;
    /** Seconds before the coming rift that players were told about, and the ground kept for it. */
    private final Set<Integer> told = new HashSet<>();
    private final Set<Key> reserved = new HashSet<>();
    private Duration untilOpen;
    private String event = "", awaited = "";

    private final Set<UUID> doomed = new HashSet<>();
    private final Map<UUID, Long> travelled = new HashMap<>();
    private final Map<UUID, Long> noticed = new HashMap<>();

    public RiftService(JavaPlugin plugin, File folder, LangManager lang, RandomGenerator random) {
        this.plugin = plugin;
        this.file = new File(folder, "rift.yml");
        this.lang = lang;
        this.random = random;
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    /** Called on every config load with the first {@code nether-rift} entry's settings, or null. */
    public void configure(RiftSettings settings) {
        this.rules = settings;
    }

    // ---------------------------------------------------------------- the run

    private record Plan(World overworld, World nether, RiftFrame up, RiftFrame down, RiftShape upShape, RiftShape downShape, RiftSettings settings,
                        int hintX, int hintZ) { }

    private static final class Run {
        final Plan plan;
        final String event;
        final Map<Key, String> saved = new LinkedHashMap<>();
        final Set<Key> guarded = new HashSet<>();
        final Set<Integer> warned = new HashSet<>();
        final Set<UUID> viewers = new HashSet<>();
        BossBar bar;
        RiftLight above, below;
        BukkitTask light;
        long age;
        boolean closing;
        Instant ends;
        Duration total = Duration.ZERO;

        Run(Plan plan, String event) {
            this.plan = plan;
            this.event = event;
        }
    }

    private record Key(String world, int x, int y, int z) { }

    public boolean open() {
        return run != null;
    }

    /** Picks both ends of the rift; refuses the start when there is no Nether or no spot. */
    public boolean prepare(WorldEvent event, RiftSettings settings, EventTrigger trigger) {
        if (run != null) return false;
        if (plan != null && usable(plan, settings)) return true;
        Msg problem = choose(settings);
        if (problem == null) return true;
        if (trigger == EventTrigger.SCHEDULE) {
            plugin.getLogger().warning(event.displayName() + " refused to start: " + lang.raw(problem));
        } else {
            lang.broadcast(problem, event.placeholders());
        }
        return false;
    }

    /**
     * Counts down to the scheduled rift: its place is picked at the first notice, so players can set
     * out before it opens. The ground there can't be built on or dug up until then.
     */
    public void upcoming(WorldEvent event, RiftSettings settings, Duration left) {
        if (run != null || settings.notices().isEmpty()) return;
        long seconds = Math.max(0, left.toSeconds());
        if (seconds > settings.notices().getFirst()) {
            if (!told.isEmpty() && event.id().equals(awaited)) forget();
            return;
        }
        untilOpen = left;
        awaited = event.id();
        this.event = event.displayName();
        int due = 0;
        for (int notice : settings.notices()) if (seconds <= notice) due = notice;
        if (told.contains(due)) return;
        for (int notice : settings.notices()) if (notice >= due) told.add(notice);
        if (plan == null || !usable(plan, settings)) {
            Msg problem = choose(settings);
            if (problem != null) {
                plugin.getLogger().warning(event.displayName() + " has no place yet: " + lang.raw(problem));
                return;
            }
        }
        // Rounded to the notice unless the server was down when it was due.
        Duration shown = due - seconds <= 2 ? Duration.ofSeconds(due) : Duration.ofSeconds(seconds);
        Bukkit.getServer().sendMessage(lang.prefixed(soonMessage(plan), where(plan, event.displayName(), shown)));
        for (Player player : Bukkit.getOnlinePlayers()) {
            player.playSound(player.getLocation(), Sound.BLOCK_AMETHYST_BLOCK_RESONATE, 1f, .6f);
        }
    }

    /** Tells someone who joins between the first notice and the opening. */
    public void sendUpcoming(Player player) {
        if (run != null || plan == null || told.isEmpty() || untilOpen == null) return;
        lang.send(player, soonMessage(plan), where(plan, event, Duration.ofSeconds(Math.max(1, untilOpen.toSeconds()))));
    }

    private void forget() {
        plan = null;
        told.clear();
        reserved.clear();
        untilOpen = null;
    }

    /** Whether the place picked at the first notice will still do. */
    private boolean usable(Plan plan, RiftSettings settings) {
        if (!plan.settings().equals(settings) || Bukkit.getWorld(plan.overworld().getUID()) == null
                || Bukkit.getWorld(plan.nether().getUID()) == null) return false;
        Set<ChunkCoord> claims = new CountriesClaims().claimsByWorld().getOrDefault(plan.overworld().getName(), Set.of());
        return !nearClaim(claims, plan.up().x() >> 4, plan.up().z() >> 4, settings.claimMarginChunks())
                && !touchesContainers(plan.overworld(), plan.up()) && !touchesContainers(plan.nether(), plan.down());
    }

    /** Picks a new place for both ends; returns what stands in the way, or null. */
    private Msg choose(RiftSettings settings) {
        plan = null;
        reserved.clear();
        World overworld = world(settings.world(), World.Environment.NORMAL);
        World nether = world(settings.nether(), World.Environment.NETHER);
        Msg problem = null;
        RiftFrame up = null, down = null;
        if (overworld == null || nether == null) {
            problem = Msg.RIFT_NO_NETHER;
        } else {
            up = findSurface(overworld, settings);
            if (up == null) problem = Msg.RIFT_NO_SPOT;
            else down = findNether(nether, overworld, up);
        }
        if (problem != null) return problem;
        int hintX = up.centre().x(), hintZ = up.centre().z();
        if (settings.hintRadius() > 0) {
            double angle = random.nextDouble() * Math.PI * 2, distance = Math.sqrt(random.nextDouble()) * settings.hintRadius();
            hintX += (int) Math.round(Math.cos(angle) * distance);
            hintZ += (int) Math.round(Math.sin(angle) * distance);
        }
        World above = overworld, below = nether;
        int floor = down.y();
        RiftShape upShape = RiftShape.of(up, settings.beam() ? RiftShape.Size.GIANT : RiftShape.Size.SMALL, (x, z) -> surface(above, x, z), random);
        RiftShape downShape = RiftShape.of(down, RiftShape.Size.SMALL, (x, z) -> cavern(below, x, floor, z), random);
        plan = new Plan(overworld, nether, up, down, upShape, downShape, settings, hintX, hintZ);
        reserve(overworld, up, plan.upShape());
        reserve(nether, down, plan.downShape());
        return null;
    }

    public void open(WorldEvent event) {
        Plan plan = this.plan;
        forget();
        if (plan == null) return;
        Run run = new Run(plan, event.displayName());
        build(run, plan.overworld(), plan.up(), plan.upShape(), false);
        build(run, plan.nether(), plan.down(), plan.downShape(), true);
        save(run);
        run.ends = event.endsAt().orElse(null);
        if (run.ends != null) run.total = Duration.between(Instant.now(), run.ends);
        run.bar = BossBar.bossBar(Component.empty(), 1f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        this.run = run;
        plan.overworld().playSound(location(plan.overworld(), plan.up().centre()), Sound.BLOCK_END_PORTAL_SPAWN, 4f, .6f);
        run.above = new RiftLight(plan.overworld(), plan.up(), plan.upShape().size(), random);
        run.below = new RiftLight(plan.nether(), plan.down(), plan.downShape().size(), random);
        run.light = Bukkit.getScheduler().runTaskTimer(plugin, () -> shine(run), 1L, RiftLight.STEP);
        // After the generic "has begun" line, which WorldEvent sends once onStart returns.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (this.run == run) Bukkit.getServer().sendMessage(lang.prefixed(openedMessage(run), where(run)));
        });
    }

    public void tick(WorldEvent event) {
        Run run = this.run;
        if (run == null) return;
        Duration left = run.ends == null ? null : Duration.between(Instant.now(), run.ends);
        if (left != null && left.isNegative()) left = Duration.ZERO;
        updateBar(run, left);
        if (left != null) warn(run, left);
        run.closing = left != null && left.toSeconds() <= 60;
    }

    public void close(StopReason reason) {
        forget();
        Run run = this.run;
        if (run == null) return;
        this.run = null;
        dark(run);
        hideBar(run);
        boolean forReal = reason == StopReason.FINISHED || reason == StopReason.COMMAND;
        List<String> lost = new ArrayList<>();
        for (Player player : List.copyOf(run.plan.nether().getPlayers())) {
            if (forReal) {
                if (!run.plan.settings().killOnClose() || exempt(player)) continue;
                lost.add(player.getName());
                kill(player);
            } else if (run.plan.settings().rescueOnRestart()) {
                // A restart or reload is nobody's fault: bring them back instead.
                player.teleport(landing(run.plan.overworld(), run.plan.up()), TeleportCause.PLUGIN);
                lang.send(player, Msg.RIFT_RESCUED);
            }
        }
        restore(run.saved);
        file.delete();
        if (!lost.isEmpty()) lang.broadcast(Msg.RIFT_LOST, Placeholder.unparsed("names", String.join(", ", lost)));
    }

    /** Puts back blocks from a rift that was open when the server stopped without closing it. */
    public void recover() {
        if (!file.isFile()) return;
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<Key, String> saved = new LinkedHashMap<>();
        for (String side : List.of("overworld", "nether")) {
            String world = yaml.getString(side);
            if (world == null) continue;
            for (String line : yaml.getStringList(side + "-blocks")) {
                String[] parts = line.split(" ", 4);
                if (parts.length < 4) continue;
                try {
                    saved.put(new Key(world, Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2])), parts[3]);
                } catch (NumberFormatException ignored) {
                    // Skip a damaged line, keep the rest.
                }
            }
        }
        restore(saved);
        file.delete();
        plugin.getLogger().info("Closed a Nether rift left open by the last shutdown (" + saved.size() + " blocks restored).");
    }

    /** Hides the boss bar; the blocks are put back by {@link #close} when the manager stops the event. */
    public void shutdown() {
        if (run == null) return;
        dark(run);
        hideBar(run);
    }

    public List<Location> mapBounds() {
        Run run = this.run;
        if (run == null) return List.of();
        int r = run.plan.settings().hintRadius() > 0 ? run.plan.settings().hintRadius() : 6;
        World w = run.plan.overworld();
        return List.of(new Location(w, run.plan.hintX() - r, 0, run.plan.hintZ() - r),
                new Location(w, run.plan.hintX() + r, 0, run.plan.hintZ() + r));
    }

    public void sendLocation(Player player) {
        Run run = this.run;
        if (run == null) return;
        lang.sendRaw(player, run.plan.settings().hintRadius() > 0 ? Msg.RIFT_LOCATION_NEAR : Msg.RIFT_LOCATION, where(run));
    }

    private Msg openedMessage(Run run) {
        return run.plan.settings().hintRadius() > 0 ? Msg.RIFT_OPENED_NEAR : Msg.RIFT_OPENED;
    }

    private static Msg soonMessage(Plan plan) {
        return plan.settings().hintRadius() > 0 ? Msg.RIFT_SOON_NEAR : Msg.RIFT_SOON;
    }

    private TagResolver[] where(Run run) {
        return where(run.plan, run.event, run.ends == null ? null : Duration.between(Instant.now(), run.ends));
    }

    private static TagResolver[] where(Plan plan, String event, Duration left) {
        RiftFrame.Pos c = plan.up().centre();
        boolean hint = plan.settings().hintRadius() > 0;
        return new TagResolver[]{
                Placeholder.unparsed("event", event),
                Placeholder.unparsed("x", String.valueOf(hint ? plan.hintX() : c.x())),
                Placeholder.unparsed("y", String.valueOf(c.y())),
                Placeholder.unparsed("z", String.valueOf(hint ? plan.hintZ() : c.z())),
                Placeholder.unparsed("remaining", left == null ? "—" : Durations.format(left))
        };
    }

    // ---------------------------------------------------------------- countdown

    private void updateBar(Run run, Duration left) {
        Location portal = location(run.plan.overworld(), run.plan.up().centre());
        double radius = run.plan.settings().bossbarRadius();
        Set<UUID> now = new HashSet<>();
        for (Player player : Bukkit.getOnlinePlayers()) {
            World w = player.getWorld();
            boolean near = w.equals(run.plan.nether())
                    || (radius > 0 && w.equals(run.plan.overworld()) && player.getLocation().distanceSquared(portal) <= radius * radius);
            if (near) now.add(player.getUniqueId());
        }
        String remaining = left == null ? "—" : Durations.format(left);
        run.bar.name(lang.render(Msg.RIFT_BOSSBAR, Placeholder.unparsed("remaining", remaining)));
        float progress = left == null || run.total.isZero() ? 1f
                : (float) Math.max(0, Math.min(1, left.toMillis() / (double) run.total.toMillis()));
        run.bar.progress(progress);
        run.bar.color(left != null && left.getSeconds() <= 60 ? BossBar.Color.RED : BossBar.Color.PURPLE);
        for (UUID id : now) {
            Player player = Bukkit.getPlayer(id);
            if (player != null && run.viewers.add(id)) player.showBossBar(run.bar);
        }
        for (UUID id : List.copyOf(run.viewers)) {
            if (now.contains(id)) continue;
            run.viewers.remove(id);
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.hideBossBar(run.bar);
        }
    }

    private void hideBar(Run run) {
        if (run.bar == null) return;
        for (UUID id : run.viewers) {
            Player player = Bukkit.getPlayer(id);
            if (player != null) player.hideBossBar(run.bar);
        }
        run.viewers.clear();
    }

    private void warn(Run run, Duration left) {
        long seconds = left.toSeconds();
        for (int threshold : run.plan.settings().warnings()) {
            if (seconds > threshold || run.warned.contains(threshold)) continue;
            run.warned.add(threshold);
            // A rift shorter than the threshold would warn at once; that is what the opening line is for.
            if (run.total.toSeconds() <= threshold) continue;
            RiftFrame.Pos back = run.plan.down().centre();
            TagResolver[] tags = {
                    Placeholder.unparsed("remaining", Durations.format(Duration.ofSeconds(threshold))),
                    Placeholder.unparsed("x", String.valueOf(back.x())),
                    Placeholder.unparsed("y", String.valueOf(back.y())),
                    Placeholder.unparsed("z", String.valueOf(back.z()))
            };
            for (Player player : run.plan.nether().getPlayers()) {
                lang.send(player, Msg.RIFT_WARNING, tags);
                if (threshold <= 60) {
                    player.showTitle(Title.title(lang.render(Msg.RIFT_WARNING_TITLE, tags),
                            lang.render(Msg.RIFT_WARNING_SUBTITLE, tags)));
                }
                player.playSound(player.getLocation(), Sound.BLOCK_BELL_USE, 1f, .7f);
            }
            break;
        }
    }

    // ---------------------------------------------------------------- the tear

    private void shine(Run run) {
        run.age += RiftLight.STEP;
        run.above.draw(run.age, run.closing);
        run.below.draw(run.age, run.closing);
        if (run.age % 80 < RiftLight.STEP) {
            hum(run.plan.overworld(), run.plan.up());
            hum(run.plan.nether(), run.plan.down());
        }
        Plan plan = run.plan;
        for (Player player : List.copyOf(plan.overworld().getPlayers())) step(player, plan.up(), plan.nether(), plan.down());
        for (Player player : List.copyOf(plan.nether().getPlayers())) step(player, plan.down(), plan.overworld(), plan.up());
    }

    private static void dark(Run run) {
        run.light.cancel();
    }

    private static void hum(World world, RiftFrame frame) {
        RiftFrame.Pos c = frame.centre();
        if (world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) {
            world.playSound(location(world, c), Sound.BLOCK_BEACON_AMBIENT, 1.2f, 1.4f);
        }
    }

    /** Takes a player who walked into the tear to the other end. */
    private void step(Player player, RiftFrame from, World world, RiftFrame to) {
        Location at = player.getLocation();
        if (!from.touches(at.getX(), at.getY(), at.getZ()) || player.isDead() || player.isInsideVehicle()
                || player.getGameMode() == GameMode.SPECTATOR || !cooled(travelled, player, TRAVEL_COOLDOWN_MS)) return;
        Location target = landing(world, to);
        player.teleportAsync(target, TeleportCause.PLUGIN).thenAccept(done -> {
            if (done) player.playSound(target, Sound.BLOCK_PORTAL_TRAVEL, .4f, 1f);
        });
    }

    // ---------------------------------------------------------------- finding a spot

    private World world(String name, World.Environment environment) {
        if (name != null && !name.isBlank()) {
            World w = Bukkit.getWorld(name);
            return w != null && w.getEnvironment() == environment ? w : null;
        }
        for (World w : Bukkit.getWorlds()) if (w.getEnvironment() == environment) return w;
        return null;
    }

    private RiftFrame findSurface(World world, RiftSettings settings) {
        Location spawn = world.getSpawnLocation();
        Set<ChunkCoord> claims = new CountriesClaims().claimsByWorld().getOrDefault(world.getName(), Set.of());
        // Open, even ground shows the whole gate; without any, the most open place found will do.
        RiftFrame best = null;
        int fewest = Integer.MAX_VALUE;
        for (int attempt = 0; attempt < settings.attempts(); attempt++) {
            double angle = random.nextDouble() * Math.PI * 2;
            double distance = settings.minDistance() + random.nextDouble() * (settings.maxDistance() - settings.minDistance());
            int x = spawn.getBlockX() + (int) Math.round(Math.cos(angle) * distance);
            int z = spawn.getBlockZ() + (int) Math.round(Math.sin(angle) * distance);
            if (!world.getWorldBorder().isInside(new Location(world, x, 64, z))) continue;
            if (nearClaim(claims, x >> 4, z >> 4, settings.claimMarginChunks())) continue;
            RiftFrame frame = surfaceFrame(world, x, z, random.nextBoolean());
            if (frame == null) continue;
            int hidden = hidden(world, frame);
            if (hidden == 0) return frame;
            if (hidden < fewest) {
                fewest = hidden;
                best = frame;
            }
        }
        return best;
    }

    /** How many spots around a place are too steep, under water or under trees for the gate to show well. */
    private static int hidden(World world, RiftFrame frame) {
        int hidden = 0;
        for (int along = -14; along <= 14; along += 2) {
            for (int across = -14; across <= 14; across += 2) {
                RiftFrame.Pos p = frame.at(along, 0, across);
                int y = surface(world, p.x(), p.z());
                if (y == RiftShape.NO_GROUND || Math.abs(y - frame.y()) > (Math.abs(across) <= 2 ? 2 : 5)
                        || world.getHighestBlockYAt(p.x(), p.z(), HeightMap.MOTION_BLOCKING) > y + 2) hidden++;
            }
        }
        return hidden;
    }

    private static boolean nearClaim(Set<ChunkCoord> claims, int cx, int cz, int margin) {
        if (claims.isEmpty()) return false;
        for (int dx = -margin; dx <= margin; dx++) {
            for (int dz = -margin; dz <= margin; dz++) {
                if (claims.contains(new ChunkCoord(cx + dx, cz + dz))) return true;
            }
        }
        return false;
    }

    /** A frame on dry, nearly flat ground at {@code (x, z)}, or null. Only already generated chunks are used. */
    private RiftFrame surfaceFrame(World world, int x, int z, boolean alongX) {
        RiftFrame probe = new RiftFrame(x, 0, z, alongX);
        for (RiftFrame.Pos column : probe.floor()) {
            if (!world.isChunkGenerated(column.x() >> 4, column.z() >> 4)) return null;
        }
        int ground = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        if (ground < world.getSeaLevel() - 1) return null;
        for (RiftFrame.Pos column : probe.floor()) {
            int y = world.getHighestBlockYAt(column.x(), column.z(), HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (Math.abs(y - ground) > 1) return null;
            Block top = world.getBlockAt(column.x(), y, column.z());
            if (!top.getType().isSolid() || top.isLiquid() || Tag.LEAVES.isTagged(top.getType())) return null;
            if (top.getRelative(0, 1, 0).isLiquid()) return null;
        }
        RiftFrame frame = new RiftFrame(x, ground, z, alongX);
        return touchesContainers(world, frame) ? null : frame;
    }

    /** The Nether end, near the overworld end's scaled position, on solid ground with headroom if possible. */
    private RiftFrame findNether(World nether, World overworld, RiftFrame up) {
        double scale = overworld.getCoordinateScale() / nether.getCoordinateScale();
        int cx = (int) Math.floor(up.x() * scale), cz = (int) Math.floor(up.z() * scale);
        var border = nether.getWorldBorder();
        double half = border.getSize() / 2 - 8;
        cx = (int) Math.max(border.getCenter().getX() - half, Math.min(border.getCenter().getX() + half, cx));
        cz = (int) Math.max(border.getCenter().getZ() - half, Math.min(border.getCenter().getZ() + half, cz));
        int top = Math.min(nether.getMaxHeight() - 8, 110), bottom = Math.max(nether.getMinHeight() + 8, 32);
        for (int r = 0; r <= 8; r += 2) {
            for (int dx = -r; dx <= r; dx += 2) {
                for (int dz = -r; dz <= r; dz += 2) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != r) continue;
                    int x = cx + dx, z = cz + dz;
                    for (int y = top; y >= bottom; y--) {
                        if (!roomAt(nether, x, y, z)) continue;
                        RiftFrame frame = new RiftFrame(x, y, z, up.alongX());
                        if (fits(nether, frame) && !touchesContainers(nether, frame)) return frame;
                    }
                }
            }
        }
        // Nothing open nearby: carve a chamber at a middle height, as vanilla does for a new portal.
        return new RiftFrame(cx, 70, cz, up.alongX());
    }

    private static boolean roomAt(World world, int x, int y, int z) {
        if (!world.getBlockAt(x, y, z).getType().isSolid()) return false;
        for (int up = 1; up <= 4; up++) {
            if (!world.getBlockAt(x, y + up, z).isPassable()) return false;
        }
        return true;
    }

    private static boolean fits(World world, RiftFrame frame) {
        for (RiftFrame.Pos p : frame.floor()) {
            Block floor = world.getBlockAt(p.x(), p.y(), p.z());
            if (!floor.getType().isSolid()) return false;
            for (int up = 1; up <= 4; up++) {
                Block above = floor.getRelative(0, up, 0);
                if (above.isLiquid() || above.getType().isSolid()) return false;
            }
        }
        return true;
    }

    /** Chests, furnaces and the like would lose their contents to the rift and come back empty. */
    private static boolean touchesContainers(World world, RiftFrame frame) {
        for (RiftFrame.Pos p : frame.all()) {
            if (world.getBlockAt(p.x(), p.y(), p.z()).getState(false) instanceof TileState) return true;
        }
        return false;
    }

    // ---------------------------------------------------------------- blocks

    private void build(Run run, World world, RiftFrame frame, RiftShape shape, boolean nether) {
        BlockData air = Material.AIR.createBlockData();
        // Holes in the floor are filled with the ground around them, so nothing but light marks the place.
        Block ground = world.getBlockAt(frame.x(), frame.y(), frame.z());
        BlockData fill = nether ? Material.BLACKSTONE.createBlockData()
                : ground.getType().isOccluding() && !ground.getType().hasGravity() ? ground.getBlockData() : Material.STONE.createBlockData();
        if (nether) {
            for (RiftFrame.Pos p : frame.shell()) {
                Block block = world.getBlockAt(p.x(), p.y(), p.z());
                if (block.getType() == Material.LAVA || block.getType() == Material.FIRE) set(run, block, fill, false);
            }
        }
        for (RiftFrame.Pos p : frame.floor()) {
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (!block.getType().isSolid() || block.getType() == Material.MAGMA_BLOCK) set(run, block, fill, true);
            else run.guarded.add(key(block));
        }
        for (RiftFrame.Pos p : frame.clearance()) set(run, world.getBlockAt(p.x(), p.y(), p.z()), air, true);
        Map<Material, BlockData> data = new HashMap<>();
        for (Map.Entry<RiftFrame.Pos, Material> e : shape.blocks().entrySet()) {
            RiftFrame.Pos p = e.getKey();
            if (p.y() <= world.getMinHeight() || p.y() >= world.getMaxHeight()) continue;
            Block block = world.getBlockAt(p.x(), p.y(), p.z());
            if (block.getType() == Material.BEDROCK || block.getState(false) instanceof TileState) continue;
            if (e.getValue() == Material.AIR && block.isEmpty()) {
                run.guarded.add(key(block));
                continue;
            }
            set(run, block, data.computeIfAbsent(e.getValue(), Material::createBlockData), true);
        }
        free(world, frame, shape);
    }

    /** People gather where the rift was announced: nobody may be left inside its crystals. */
    private static void free(World world, RiftFrame frame, RiftShape shape) {
        Location landing = landing(world, frame);
        for (Player player : List.copyOf(world.getPlayers())) {
            if (player.getGameMode() == GameMode.SPECTATOR || player.getLocation().distanceSquared(landing) > 60 * 60) continue;
            var box = player.getBoundingBox();
            boolean stuck = false;
            for (int x = (int) Math.floor(box.getMinX()); x <= Math.floor(box.getMaxX()); x++) {
                for (int y = (int) Math.floor(box.getMinY() + .1); y <= Math.floor(box.getMaxY()); y++) {
                    for (int z = (int) Math.floor(box.getMinZ()); z <= Math.floor(box.getMaxZ()); z++) {
                        stuck |= shape.blocks().containsKey(new RiftFrame.Pos(x, y, z)) && world.getBlockAt(x, y, z).getType().isSolid();
                    }
                }
            }
            if (stuck) player.teleport(landing, TeleportCause.PLUGIN);
        }
    }

    private void reserve(World world, RiftFrame frame, RiftShape shape) {
        for (RiftFrame.Pos p : frame.all()) reserved.add(new Key(world.getName(), p.x(), p.y(), p.z()));
        for (RiftFrame.Pos p : shape.blocks().keySet()) reserved.add(new Key(world.getName(), p.x(), p.y(), p.z()));
    }

    /** The top of the ground in the open, or nothing on water and trees. */
    private static int surface(World world, int x, int z) {
        if (!world.isChunkGenerated(x >> 4, z >> 4)) return RiftShape.NO_GROUND;
        int y = world.getHighestBlockYAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
        Material top = world.getBlockAt(x, y, z).getType();
        return top.isSolid() && !Tag.LOGS.isTagged(top) && !Tag.LEAVES.isTagged(top) ? y : RiftShape.NO_GROUND;
    }

    /** The Nether has a roof, so its ground is looked for around the height of the rift. */
    private static int cavern(World world, int x, int y, int z) {
        for (int at = y + 3; at >= y - 5; at--) {
            if (world.getBlockAt(x, at, z).getType().isSolid() && world.getBlockAt(x, at + 1, z).isEmpty()) return at;
        }
        return RiftShape.NO_GROUND;
    }

    private void set(Run run, Block block, BlockData data, boolean guard) {
        Key key = key(block);
        run.saved.putIfAbsent(key, block.getBlockData().getAsString());
        block.setBlockData(data, false);
        if (guard) run.guarded.add(key);
    }

    private void restore(Map<Key, String> saved) {
        // Portal blocks first, so nothing around them is updated against a half-removed frame.
        List<Map.Entry<Key, String>> entries = new ArrayList<>(saved.entrySet());
        BlockData air = Material.AIR.createBlockData();
        for (Map.Entry<Key, String> e : entries) {
            Block block = block(e.getKey());
            if (block != null && block.getType() == Material.NETHER_PORTAL) block.setBlockData(air, false);
        }
        for (Map.Entry<Key, String> e : entries) {
            Block block = block(e.getKey());
            if (block == null) continue;
            try {
                block.setBlockData(Bukkit.createBlockData(e.getValue()), false);
            } catch (IllegalArgumentException bad) {
                plugin.getLogger().warning("Could not restore " + e.getKey() + " to " + e.getValue());
            }
        }
    }

    private void save(Run run) {
        YamlConfiguration yaml = new YamlConfiguration();
        Map<String, List<String>> byWorld = new LinkedHashMap<>();
        for (Map.Entry<Key, String> e : run.saved.entrySet()) {
            Key k = e.getKey();
            byWorld.computeIfAbsent(k.world(), w -> new ArrayList<>()).add(k.x() + " " + k.y() + " " + k.z() + " " + e.getValue());
        }
        yaml.set("overworld", run.plan.overworld().getName());
        yaml.set("overworld-blocks", byWorld.getOrDefault(run.plan.overworld().getName(), List.of()));
        yaml.set("nether", run.plan.nether().getName());
        yaml.set("nether-blocks", byWorld.getOrDefault(run.plan.nether().getName(), List.of()));
        try {
            file.getParentFile().mkdirs();
            yaml.save(file);
        } catch (IOException e) {
            plugin.getLogger().warning("Could not save " + file + ": " + e.getMessage());
        }
    }

    private static Key key(Block block) {
        return new Key(block.getWorld().getName(), block.getX(), block.getY(), block.getZ());
    }

    private static Block block(Key key) {
        World world = Bukkit.getWorld(key.world());
        return world == null ? null : world.getBlockAt(key.x(), key.y(), key.z());
    }

    private static Location location(World world, RiftFrame.Pos p) {
        return new Location(world, p.x() + .5, p.y() + .5, p.z() + .5);
    }

    private static Location landing(World world, RiftFrame frame) {
        double[] l = frame.landing();
        return new Location(world, l[0], l[1], l[2], (float) l[3], 0f);
    }

    private boolean guarded(Block block) {
        Run run = this.run;
        if (run != null) return run.guarded.contains(key(block));
        return !reserved.isEmpty() && reserved.contains(key(block));
    }

    private World netherWorld() {
        if (run != null) return run.plan.nether();
        return rules == null ? null : world(rules.nether(), World.Environment.NETHER);
    }

    private boolean closedRules() {
        return rules != null && rules.banPlayerPortals() && run == null;
    }

    private static boolean exempt(Player player) {
        return player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR
                || player.hasPermission(BYPASS);
    }

    private void kill(Player player) {
        doomed.add(player.getUniqueId());
        player.setHealth(0);
    }

    // ---------------------------------------------------------------- listeners

    /** Lighting a frame, or the game building the far end of one. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPortalCreate(PortalCreateEvent event) {
        if (rules == null || !rules.banPlayerPortals()) return;
        if (event.getReason() != PortalCreateEvent.CreateReason.FIRE
                && event.getReason() != PortalCreateEvent.CreateReason.NETHER_PAIR) return;
        event.setCancelled(true);
        if (event.getEntity() instanceof Player player && cooled(noticed, player, NOTICE_COOLDOWN_MS)) {
            lang.send(player, Msg.RIFT_PORTAL_BLOCKED);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerPortal(PlayerPortalEvent event) {
        if (event.getCause() == TeleportCause.NETHER_PORTAL && rules != null && rules.banPlayerPortals()) event.setCancelled(true);
    }

    /** Mobs and items do not travel: the vanilla route would build a portal of its own. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityPortal(EntityPortalEvent event) {
        if (rules == null || !rules.banPlayerPortals()) return;
        if (event.getPortalType() == PortalType.NETHER) event.setCancelled(true);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        World nether = netherWorld();
        if (nether == null || !closedRules() || !player.getWorld().equals(nether)) return;
        if (rules == null || !rules.killOnClose()) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!player.isOnline() || !player.getWorld().equals(nether) || !closedRules() || exempt(player)) return;
            lang.send(player, Msg.RIFT_CLOSED_AWAY);
            kill(player);
        }, 20L);
    }

    /** A respawn anchor would put the player back where the rift no longer reaches. */
    @EventHandler(priority = EventPriority.HIGH)
    public void onRespawn(PlayerRespawnEvent event) {
        World nether = netherWorld();
        if (nether == null || !closedRules() || !nether.equals(event.getRespawnLocation().getWorld())) return;
        World overworld = world(rules.world(), World.Environment.NORMAL);
        if (overworld != null) event.setRespawnLocation(overworld.getSpawnLocation());
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        if (!doomed.remove(event.getPlayer().getUniqueId())) return;
        event.deathMessage(lang.render(Msg.RIFT_DEATH, Placeholder.component("player", event.getPlayer().name())));
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        if (guarded(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        if (guarded(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        if (guarded(event.getBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFlow(BlockFromToEvent event) {
        if (guarded(event.getToBlock())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent event) {
        event.blockList().removeIf(this::guarded);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent event) {
        event.blockList().removeIf(this::guarded);
    }

    private static boolean cooled(Map<UUID, Long> stamps, Player player, long ms) {
        long now = System.currentTimeMillis();
        Long last = stamps.get(player.getUniqueId());
        if (last != null && now - last < ms) return false;
        stamps.put(player.getUniqueId(), now);
        return true;
    }
}
