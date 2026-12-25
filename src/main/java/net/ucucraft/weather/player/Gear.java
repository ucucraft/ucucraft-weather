package net.ucucraft.weather.player;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import net.ucucraft.weather.Lang;
import net.ucucraft.weather.WeatherPlugin;
import net.ucucraft.weather.model.Conditions;
import net.ucucraft.weather.model.Vec;
import net.ucucraft.weather.world.Snapshot;
import org.bukkit.Bukkit;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * What the season and weather items from UcucraftItems do. Items are known by their id; the plugin
 * draws them and Mobs drops them. Clothing moves the felt temperature toward comfort, instruments add a
 * reading to the season line, boots change footing, the umbrella shelters and glides, the waterskin
 * cools and the almanac opens the weather screen. Wings fold in the weather that beats them (gear.wings).
 * Without UcucraftItems none of this runs.
 */
public final class Gear implements Listener {
    private static final Material[] SNOW = {Material.SNOW, Material.SNOW_BLOCK, Material.POWDER_SNOW};
    private static final Material[] ICE = {Material.ICE, Material.PACKED_ICE, Material.BLUE_ICE, Material.FROSTED_ICE};

    private final WeatherPlugin plugin;
    private final NamespacedKey sips;
    /** Timed warmth or cooling from a drink or a meal. */
    private record Buff(double cold, double heat, long until) {}

    private final Map<UUID, List<Buff>> buffs = new HashMap<>();
    private Object api;

    public Gear(WeatherPlugin plugin) {
        this.plugin = plugin;
        this.sips = new NamespacedKey(plugin, "sips");
    }

    private ConfigurationSection config() {
        ConfigurationSection s = plugin.getConfig().getConfigurationSection("gear");
        return s != null ? s : plugin.getConfig().createSection("gear");
    }

    public boolean enabled() {
        return config().getBoolean("enabled", true) && Bukkit.getPluginManager().isPluginEnabled("UcucraftItems");
    }

    /** The UcucraftItems id of a stack, or null. */
    public String id(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !stack.hasItemMeta()) return null;
        try {
            if (!(api instanceof net.ucucraft.items.api.ItemsApi)) {
                api = Bukkit.getServicesManager().load(net.ucucraft.items.api.ItemsApi.class);
                if (api == null) return null;
            }
            return ((net.ucucraft.items.api.ItemsApi) api).id(stack);
        } catch (NoClassDefFoundError e) {
            return null;
        }
    }

    private String worn(Player p, EquipmentSlot slot) {
        return id(p.getInventory().getItem(slot));
    }

    public boolean holds(Player p, String item) {
        return item.equals(id(p.getInventory().getItemInMainHand())) || item.equals(id(p.getInventory().getItemInOffHand()));
    }

    // ------------------------------------------------------------------ temperature

    /** The snapshot as this player feels it in what they wear and hold. */
    public Snapshot dress(Player p, Snapshot snap, Conditions.Thresholds thresholds) {
        if (!enabled()) return snap;
        double delta = delta(p, snap);
        if (Math.abs(delta) < 1e-6) return snap;
        var set = EnumSet.noneOf(Conditions.class);
        set.addAll(snap.conditions());
        set.remove(Conditions.HEAT);
        set.remove(Conditions.COLD);
        double felt = snap.felt() + delta;
        if (felt >= thresholds.heat()) set.add(Conditions.HEAT);
        if (felt <= thresholds.cold()) set.add(Conditions.COLD);
        return new Snapshot(snap.local(), snap.weather(), snap.temperature(), set, snap.date(), snap.exposed(),
            snap.heatSource() + delta, snap.aurora(), snap.outlook());
    }

    /** Warm clothes help below comfort and never push you past it; light ones cool you above it. */
    double delta(Player p, Snapshot snap) {
        var c = config();
        List<Double> comfort = c.getDoubleList("comfort");
        double low = comfort.size() == 2 ? comfort.get(0) : 12, high = comfort.size() == 2 ? comfort.get(1) : 24;
        double cold = 0, heat = 0;
        boolean sun = snap.exposed() && snap.conditions().contains(Conditions.DAY);
        var worn = c.getConfigurationSection("worn");
        if (worn != null) for (EquipmentSlot slot : new EquipmentSlot[]{EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET}) {
            String id = worn(p, slot);
            var item = id == null ? null : worn.getConfigurationSection(id);
            if (item == null || item.getBoolean("sun", false) && !sun) continue;
            cold += item.getDouble("cold");
            heat += item.getDouble("heat");
        }
        var held = c.getConfigurationSection("held");
        if (held != null) for (ItemStack stack : new ItemStack[]{p.getInventory().getItemInMainHand(), p.getInventory().getItemInOffHand()}) {
            String id = id(stack);
            var item = id == null ? null : held.getConfigurationSection(id);
            if (item == null) continue;
            cold += item.getDouble("cold");
            heat += item.getDouble("heat");
        }
        var active = buffs.get(p.getUniqueId());
        if (active != null) {
            long now = System.currentTimeMillis();
            active.removeIf(b -> b.until() <= now);
            for (Buff b : active) {
                cold += b.cold();
                heat += b.heat();
            }
        }
        // A country relic helps both ways: warmer in the cold, cooler in the heat.
        double temper = net.ucucraft.weather.integration.Claims.temper(p);
        cold += temper;
        heat -= temper;
        return shift(snap.felt(), low, high, cold, heat);
    }

    /** Degrees added to the felt temperature t by clothing worth `cold` and `heat` degrees, with comfort [low, high]. */
    static double shift(double t, double low, double high, double cold, double heat) {
        if (t < low && cold > 0) return Math.min(cold, low - t);
        if (t > high && heat != 0) return heat < 0 ? Math.max(heat, high - t) : heat;
        return 0;
    }

    // ------------------------------------------------------------------ shelter and footing

    /** An open umbrella in either hand counts as a roof for rain, snow and sun. */
    public boolean sheltered(Player p) {
        return enabled() && holds(p, "umbrella");
    }

    /** Hobnail boots ignore slippery ground. */
    public boolean surefooted(Player p) {
        return enabled() && "hobnail_boots".equals(worn(p, EquipmentSlot.FEET));
    }

    /** Snowshoes on snow and skates on ice: hidden speed, refreshed every player update. */
    public void footing(Player p, int ticks) {
        if (!enabled() || p.isFlying() || p.isInsideVehicle()) return;
        String boots = worn(p, EquipmentSlot.FEET);
        if (boots == null) return;
        var below = p.getLocation().getBlock();
        Material at = below.getType(), under = below.getRelative(0, -1, 0).getType();
        int level = -1;
        if (boots.equals("snowshoes") && (is(at, SNOW) || is(under, SNOW))) level = config().getInt("snowshoes.speed", 1) - 1;
        if (boots.equals("ice_skates") && is(under, ICE)) level = config().getInt("ice-skates.speed", 2) - 1;
        if (level >= 0) p.addPotionEffect(new PotionEffect(PotionEffectType.SPEED, ticks, level, true, false, false));
    }

    private static boolean is(Material m, Material[] set) {
        for (Material s : set) if (s == m) return true;
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void glide(PlayerMoveEvent event) {
        double dy = event.getTo().getY() - event.getFrom().getY();
        if (dy >= 0) return;
        Player p = event.getPlayer();
        // Slow falling resets the fall distance, so a glide that has begun goes on while the effect lasts.
        boolean gliding = p.hasPotionEffect(PotionEffectType.SLOW_FALLING);
        if ((p.getFallDistance() < 1.5f && !gliding) || p.isGliding() || p.isFlying() || !sheltered(p)) return;
        if (!config().getBoolean("umbrella.glide", true)) return;
        p.addPotionEffect(new PotionEffect(PotionEffectType.SLOW_FALLING, 20, 0, true, false, false));
        // Slow falling only lowers gravity: someone already dropping fast would keep that speed. The umbrella brakes
        // them down to a parasol's pace (blocks per tick), keeping their drift.
        double cap = config().getDouble("umbrella.fall-speed", 0.15);
        if (cap > 0 && dy < -cap) {
            var to = event.getTo(); var from = event.getFrom();
            p.setVelocity(new org.bukkit.util.Vector(to.getX() - from.getX(), -cap, to.getZ() - from.getZ()));
        }
    }

    // ------------------------------------------------------------------ wings

    /** Conditions that only touch wings under open sky. */
    private static final java.util.Set<Conditions> SKY =
        EnumSet.of(Conditions.RAIN, Conditions.SNOW, Conditions.STORM, Conditions.BLIZZARD, Conditions.DAY);
    /** The weather each player last felt, for wings opened between updates. */
    private final Map<UUID, Snapshot> felt = new HashMap<>();

    /** Each player update: remember the weather felt, and fold worn wings that it beats mid-flight. */
    public void wings(Player p, Snapshot snap) {
        felt.put(p.getUniqueId(), snap);
        if (!p.isGliding()) return;
        String why = folds(p, snap);
        if (why == null) return;
        p.setGliding(false);
        net.ucucraft.weather.util.ActionBars.send(plugin, p, Lang.get().plain("gear.wings-fold." + why));
    }

    /** Outside a weather world nothing folds wings. */
    public void forget(Player p) {
        felt.remove(p.getUniqueId());
    }

    @EventHandler(ignoreCancelled = true)
    public void open(org.bukkit.event.entity.EntityToggleGlideEvent event) {
        if (!event.isGliding() || !(event.getEntity() instanceof Player p)) return;
        Snapshot snap = felt.get(p.getUniqueId());
        String why = snap == null ? null : folds(p, snap);
        if (why == null) return;
        event.setCancelled(true);
        net.ucucraft.weather.util.ActionBars.send(plugin, p, Lang.get().plain("gear.wings-fold." + why));
    }

    /** The condition that keeps the wings worn on the chest shut, or null. */
    String folds(Player p, Snapshot snap) {
        if (!enabled()) return null;
        var wings = config().getConfigurationSection("wings");
        String id = wings == null ? null : worn(p, EquipmentSlot.CHEST);
        if (id == null) return null;
        for (String key : wings.getStringList(id + ".folds")) {
            Conditions c;
            try {
                c = Conditions.valueOf(key.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (snap.conditions().contains(c) && (snap.exposed() || !SKY.contains(c))) return c.key();
        }
        return null;
    }

    // ------------------------------------------------------------------ instruments

    /** Readings for the season line from instruments in either hand, in the order held. */
    public List<net.kyori.adventure.text.Component> readings(Player p, Snapshot snap) {
        var out = new ArrayList<net.kyori.adventure.text.Component>();
        if (!enabled() || snap == null) return out;
        var lang = Lang.get();
        if (holds(p, "thermometer"))
            out.add(lang.plain("gear.thermometer", "temperature", String.format(Locale.ROOT, "%.1f", snap.felt())));
        if (holds(p, "weather_vane")) {
            var wind = snap.weather().wind();
            out.add(wind.length() < .005 ? lang.plain("gear.vane-calm") : lang.plain("gear.vane",
                "direction", lang.name("compass", Vec.compass(wind.heading() + 180)),
                "strength", String.valueOf(Math.round(Math.min(1, wind.length()) * 100))));
        }
        if (holds(p, "storm_glass")) {
            var w = plugin.service().of(p.getWorld());
            var settings = plugin.service().settings();
            if (w != null && settings.dailyWeather) {
                var loc = p.getLocation();
                String region = snap.local().region();
                var tomorrow = settings.calendar.date(0, snap.date().day() + 1);
                var outlook = net.ucucraft.weather.model.DailyWeather.forecast(w.world.getSeed(), tomorrow.day(),
                    net.ucucraft.weather.model.DailyWeather.region(region, loc.getBlockX(), loc.getBlockZ()),
                    tomorrow.season().key(), settings.climate.region(region).wetness());
                out.add(lang.plain("gear.storm-glass", "outlook", lang.name("outlook", outlook.name().toLowerCase(Locale.ROOT))));
            }
        }
        return out;
    }

    public boolean instrument(Player p) {
        return enabled() && (holds(p, "thermometer") || holds(p, "weather_vane") || holds(p, "storm_glass"));
    }

    // ------------------------------------------------------------------ waterskin and almanac

    @EventHandler(priority = EventPriority.HIGH)
    public void use(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getHand() != EquipmentSlot.HAND || !enabled()) return;
        Player p = event.getPlayer();
        ItemStack stack = p.getInventory().getItemInMainHand();
        String id = id(stack);
        if ("waterskin".equals(id)) {
            event.setCancelled(true);
            drink(p, stack);
        } else if ("almanac".equals(id)) {
            event.setCancelled(true);
            plugin.openWeather(p);
            p.playSound(p.getLocation(), Sound.ITEM_BOOK_PAGE_TURN, 1f, 1f);
        }
    }

    private void drink(Player p, ItemStack stack) {
        var c = config();
        int max = Math.max(1, c.getInt("waterskin.sips", 4));
        var hit = p.rayTraceBlocks(4.5, FluidCollisionMode.SOURCE_ONLY);
        var lang = Lang.get();
        if (hit != null && hit.getHitBlock() != null && hit.getHitBlock().getType() == Material.WATER) {
            stack.editPersistentDataContainer(pdc -> pdc.set(sips, PersistentDataType.INTEGER, max));
            p.playSound(p.getLocation(), Sound.ITEM_BUCKET_FILL, 1f, 1.2f);
            net.ucucraft.weather.util.ActionBars.send(plugin, p, lang.plain("gear.refilled", "sips", String.valueOf(max)));
            return;
        }
        Integer left = stack.getPersistentDataContainer().get(sips, PersistentDataType.INTEGER);
        int now = left == null ? max : left;
        if (now <= 0) {
            net.ucucraft.weather.util.ActionBars.send(plugin, p, lang.plain("gear.empty"));
            return;
        }
        stack.editPersistentDataContainer(pdc -> pdc.set(sips, PersistentDataType.INTEGER, now - 1));
        long minutes = Math.max(1, c.getLong("waterskin.minutes", 4));
        buff(p, 0, c.getDouble("waterskin.cooling", -6), minutes);
        p.setExhaustion(0);
        p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_DRINK, 1f, 1f);
        net.ucucraft.weather.util.ActionBars.send(plugin, p, lang.plain("gear.drank", "sips", String.valueOf(now - 1), "max", String.valueOf(max)));
    }

    private void buff(Player p, double cold, double heat, double minutes) {
        var list = buffs.computeIfAbsent(p.getUniqueId(), k -> new ArrayList<>());
        list.add(new Buff(cold, heat, System.currentTimeMillis() + (long) (minutes * 60_000)));
        if (list.size() > 8) list.removeFirst();
    }

    /** Warming and cooling food and drink from gear.food: hot tea, chili stew, iced tea, salad. */
    @EventHandler(ignoreCancelled = true)
    public void eat(org.bukkit.event.player.PlayerItemConsumeEvent event) {
        if (!enabled()) return;
        String id = id(event.getItem());
        var food = id == null ? null : config().getConfigurationSection("food." + id);
        if (food == null) return;
        buff(event.getPlayer(), food.getDouble("cold"), food.getDouble("heat"), food.getDouble("minutes", 4));
    }

    @EventHandler
    public void quit(PlayerQuitEvent event) {
        buffs.remove(event.getPlayer().getUniqueId());
        auroraRolls.remove(event.getPlayer().getUniqueId());
        felt.remove(event.getPlayer().getUniqueId());
    }

    // ------------------------------------------------------------------ event drops

    private final Map<UUID, Long> auroraRolls = new HashMap<>();
    /** The chances config.yml ships with, for a config written before gear.drops existed. */
    private static final Map<String, Double> DROPS = Map.of("meteoric-iron", .35, "pumice", .25, "obsidian-glass", .08,
        "fulgurite", .6, "aurora-shard", .04);

    /** An item left behind by a weather event; gear.drops.<key> is the chance. Safe to call without Items. */
    public static void eventDrop(String key, String item, org.bukkit.Location at) {
        var plugin = org.bukkit.plugin.java.JavaPlugin.getPlugin(WeatherPlugin.class);
        if (plugin.gear() != null) plugin.gear().drop(key, item, at);
    }

    void drop(String key, String item, org.bukkit.Location at) {
        if (at == null || at.getWorld() == null || !enabled()) return;
        if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() >= config().getDouble("drops." + key, DROPS.getOrDefault(key, 0.0))) return;
        try {
            var items = Bukkit.getServicesManager().load(net.ucucraft.items.api.ItemsApi.class);
            ItemStack stack = items == null ? null : items.create(item, 1);
            // Invulnerable, or the bolt, its fire or the lava that made the find would burn it at once.
            if (stack != null) at.getWorld().dropItemNaturally(at, stack, i -> i.setInvulnerable(true));
        } catch (NoClassDefFoundError ignored) {
            // UcucraftItems went away.
        }
    }

    /** Under an aurora at night, outdoors: now and then a shard drifts down. Called with every player update. */
    public void aurora(Player p, Snapshot snap) {
        if (!snap.aurora() || !snap.exposed() || !snap.conditions().contains(Conditions.NIGHT)) return;
        long now = System.currentTimeMillis();
        Long last = auroraRolls.get(p.getUniqueId());
        if (last != null && now - last < 60_000) return;
        auroraRolls.put(p.getUniqueId(), now);
        var at = p.getLocation().add(java.util.concurrent.ThreadLocalRandom.current().nextDouble(-3, 3), 5,
            java.util.concurrent.ThreadLocalRandom.current().nextDouble(-3, 3));
        int before = at.getWorld().getNearbyEntities(at, 1, 1, 1).size();
        drop("aurora-shard", "aurora_shard", at);
        if (at.getWorld().getNearbyEntities(at, 1, 1, 1).size() > before) {
            at.getWorld().spawnParticle(org.bukkit.Particle.END_ROD, at, 30, .3, .6, .3, .02);
            p.playSound(at, Sound.BLOCK_AMETHYST_BLOCK_CHIME, 1f, 1.4f);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void lightning(org.bukkit.event.weather.LightningStrikeEvent event) {
        var at = event.getLightning().getLocation();
        var ground = at.getBlock().getType().isAir() ? at.getBlock().getRelative(0, -1, 0) : at.getBlock();
        Material m = ground.getType();
        if (m == Material.SAND || m == Material.RED_SAND || m == Material.GRAVEL || m == Material.SUSPICIOUS_SAND)
            drop("fulgurite", "fulgurite", ground.getLocation().add(.5, 1.2, .5));
    }
}
