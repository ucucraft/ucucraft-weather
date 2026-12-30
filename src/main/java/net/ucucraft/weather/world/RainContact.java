package net.ucucraft.weather.world;

import java.util.HashMap;
import java.util.Map;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.model.Conditions;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.Blaze;
import org.bukkit.entity.Enderman;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.Strider;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;

/**
 * Local rain on bodies. The world's own weather stays clear, so the server never thinks anything
 * is wet; this does what vanilla rain does: puts out burning mobs and players, keeps the sun from
 * lighting the undead, and hurts whatever can't stand water, which makes endermen teleport away.
 */
public final class RainContact implements Listener {
    /** Ticks between passes: a mob hurt by water takes damage again only after this long. */
    public static final int INTERVAL = 10;

    private final WeatherService service;

    public RainContact(WeatherService service) { this.service = service; }

    public void tick() {
        if (!service.settings().rain.wetsMobs()) return;
        for (WorldWeather w : service.worlds()) {
            // Rain is the same across a chunk, and mobs bunch up: ask once per chunk and pass.
            Map<Long, Boolean> raining = new HashMap<>();
            for (LivingEntity e : w.world.getLivingEntities()) {
                boolean burning = e.getFireTicks() > 0, sensitive = waterSensitive(e);
                if (!burning && !sensitive || e.isDead()) continue;
                Location at = e.getLocation();
                if (!open(e, at) || !raining.computeIfAbsent(chunk(at), k -> raining(w, at))) continue;
                if (burning && !e.isInLava()) {
                    e.setFireTicks(0);
                    w.world.playSound(at, Sound.ENTITY_GENERIC_EXTINGUISH_FIRE, 0.7f, 1.6f);
                }
                if (sensitive) e.damage(1, DamageSource.builder(DamageType.DROWN).build());
            }
        }
    }

    /** The sun lights the undead with a plain combust event; fire and lava use its subclasses. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSunburn(EntityCombustEvent event) {
        if (event.getClass() != EntityCombustEvent.class || !service.settings().rain.wetsMobs()) return;
        if (!(event.getEntity() instanceof LivingEntity e)) return;
        WorldWeather w = service.of(e.getWorld());
        if (w == null) return;
        Location at = e.getLocation();
        if (open(e, at) && raining(w, at)) event.setCancelled(true);
    }

    private static boolean waterSensitive(LivingEntity e) {
        return e instanceof Enderman || e instanceof Blaze || e instanceof Strider || e instanceof Snowman;
    }

    /** Nothing overhead, as vanilla measures it: from the feet or from the top of the body. */
    private static boolean open(LivingEntity e, Location at) {
        World world = at.getWorld();
        int x = at.getBlockX(), z = at.getBlockZ();
        return world.isChunkLoaded(x >> 4, z >> 4)
            && Math.floor(at.getY() + e.getHeight()) > world.getHighestBlockYAt(x, z);
    }

    /** Rain, not snow, in a biome whose rain players can see: deserts and savannas stay dry. */
    private boolean raining(WorldWeather w, Location at) {
        Block block = at.getBlock();
        return block.getHumidity() > 0 && service.snapshot(w, at, false).conditions().contains(Conditions.RAIN);
    }

    private static long chunk(Location at) {
        return (long) (at.getBlockX() >> 4) << 32 | (at.getBlockZ() >> 4) & 0xFFFFFFFFL;
    }
}
