package net.ucucraft.weather.events;

import java.util.logging.Logger;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.ucucraft.weather.WeatherService;
import net.ucucraft.weather.event.ActiveEvent;
import net.ucucraft.weather.event.CelestialType;
import net.ucucraft.weather.event.EventType;
import net.ucucraft.weather.fx.FxTimeline;
import net.ucucraft.weather.fx.SkyFx;
import net.ucucraft.weather.util.Specs.SoundSpec;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.player.PlayerBedEnterEvent;

/**
 * World-wide, at sunrise. Like the aurora it gets one roll per day, outside the weighted pool, but
 * the roll is made as the day begins, so the eclipse starts with the day. From its first tick to
 * its last the vanilla sun and moon are gone and the pack's black sun with its corona stands in the
 * sun's place, under a night-dark sky with stars. The server darkens with it through the event
 * clock, so monsters spawn and the undead stop burning; extra buffed mobs also come for players on
 * land and at sea.
 */
public final class SolarEclipse extends ActiveEvent {
    /** Ticks for the sky to fall dark at the start, and to clear again before the end. */
    static final int FADE = 40;

    public static final class Type extends CelestialType {
        final double temperature;
        /** Ticks the black sun stands in the sky. */
        final long length;
        final boolean sleep;
        final String sleepMessage;
        final EventMobs.Spec mobs;
        final SoundSpec totalitySound;

        public Type(String key, ConfigurationSection c, Logger log) {
            super(key, c, log, "daily-chance", 0.05, true);
            // Files from before the black sun split the eclipse into total and two partial phases.
            length = Math.clamp((net.ucucraft.weather.util.Specs.duration(c, "total", 330_000)
                + 2 * net.ucucraft.weather.util.Specs.duration(c, "partial", 0)) / 50, 200, 11_000);
            temperature = c.getDouble("temperature", -4);
            sleep = c.getBoolean("sleep", false);
            sleepMessage = c.getString("sleep-message", "<gray>You can't sleep while the sun is dark.");
            mobs = EventMobs.Spec.read(key, c, effects("mobs.effects", log), log);
            totalitySound = sound("totality", log);
        }

        /** Rolls as the day begins: sky events are checked every second, so it starts at sunrise. */
        @Override public boolean rollWindow(WorldWeather w) {
            return timeOfDay(w) < 200;
        }

        /** Forced starts need the whole eclipse to fit before dusk. */
        @Override public boolean inPeriod(WorldWeather w) {
            return timeOfDay(w) + length <= 12_000;
        }

        /** Lasts its set time, and never past dusk. */
        @Override public long ticksLeft(WorldWeather w) {
            return Math.min(length, 12_000 - timeOfDay(w));
        }

        @Override public String per() {
            return "per day";
        }

        @Override
        public boolean suitableAt(WeatherService service, WorldWeather world, Location at) {
            return timeOfDay(world) < 12_500;
        }

        @Override
        public ActiveEvent create(WeatherService service, WorldWeather world, EventType.Target target, long durationTicks) {
            return new SolarEclipse(this, service, world, durationTicks);
        }
    }

    private final Type type;
    private final EventMobs mobs;
    /** Whether the sky has gone fully dark, so its sound plays once. */
    private boolean dark;

    SolarEclipse(Type type, WeatherService service, WorldWeather weather, long durationTicks) {
        super(type, service, weather, null, 0, durationTicks);
        this.type = type;
        this.mobs = new EventMobs(type.mobs, new NamespacedKey("ucucraftweather", "eclipse_mob"),
            CreatureSpawnEvent.SpawnReason.CUSTOM, 0);
    }

    /** Sky darkness 0..1: full for the whole eclipse but the short fades at its two ends. */
    static double darkness(long age, long duration) {
        return Math.clamp(Math.min(age, duration - age) / (double) FADE, 0, 1);
    }

    double darkness() {
        return darkness(age, durationTicks);
    }

    @Override public boolean finished() {
        return super.finished() || !type.suitableAt(service, weather, null);
    }

    @Override
    public net.ucucraft.weather.world.FogChoice fog(double x, double z) {
        return eventFog(darkness());
    }

    @Override public double mapStrength() {
        return darkness();
    }

    /** At least the faintest look, so the black sun replaces the vanilla one from the first tick. */
    @Override
    public SkyFx.Look sky(Player p) {
        return new SkyFx.Look(SkyFx.Look.Kind.ECLIPSE, Math.max(1.0 / FxTimeline.ECLIPSE_LEVELS, darkness()));
    }

    @Override
    public int serverEclipseLevel() {
        return (int) Math.ceil(darkness() * FxTimeline.ECLIPSE_LEVELS);
    }

    @Override
    protected void update(int ticks) {
        double k = darkness();
        if (k >= 1 && !dark) {
            dark = true;
            if (type.totalitySound != null) for (Player p : world.getPlayers()) sound(type.totalitySound, p, null);
        }
        if (k > 0.5) mobs.tick(world, age, effectTicks());
    }

    private int effectTicks() {
        return (int) Math.min(Integer.MAX_VALUE, remainingTicks() + 200);
    }

    @Override
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (darkness() > 0.4) mobs.onSpawn(event, effectTicks());
    }

    @Override
    public void onBedEnter(PlayerBedEnterEvent event) {
        if (type.sleep) return;
        event.setCancelled(true);
        String text = type.text("sleep");
        if (text == null) text = type.sleepMessage;
        if (!text.isBlank()) net.ucucraft.weather.util.ActionBars.send(event.getPlayer(), MiniMessage.miniMessage().deserialize(text));
    }

    @Override
    public double temperature(double x, double z) {
        return type.temperature * darkness();
    }

    @Override
    protected Location soundSource(Player p) {
        return null;
    }
}
