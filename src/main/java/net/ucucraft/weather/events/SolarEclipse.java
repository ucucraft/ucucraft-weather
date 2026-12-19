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
 * the roll is made as the day begins, so the eclipse starts with the day. The moon slides onto the
 * square sun (the pack draws it in front of the sun) within the {@code partial} time, covers it for
 * the {@code total} time and slides off again; the event ends when the sun is clear. The sky stays
 * nearly bright until most of the sun is hidden, then falls dark for totality: stars come out and
 * the corona shows. The server darkens with it through the event clock, so monsters spawn and the
 * undead stop burning; extra buffed mobs also come for players on land and at sea.
 */
public final class SolarEclipse extends ActiveEvent {
    /** Darkness at the very end of the partial phase; totality jumps to 1. Keep below TOTALITY / 10. */
    static final double PARTIAL_DARKNESS = 0.78;

    public static final class Type extends CelestialType {
        final double temperature;
        /** Ticks for the moon to cover the sun (and again to leave it), and of full cover. */
        final long partialTicks, totalTicks;
        final boolean sleep;
        final String sleepMessage;
        final EventMobs.Spec mobs;
        final SoundSpec totalitySound;

        public Type(String key, ConfigurationSection c, Logger log) {
            super(key, c, log, "daily-chance", 0.05, true);
            partialTicks = Math.clamp(net.ucucraft.weather.util.Specs.duration(c, "partial", 90_000) / 50, 200, 5000);
            totalTicks = Math.clamp(net.ucucraft.weather.util.Specs.duration(c, "total", 150_000) / 50, 100, 6000);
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
            return timeOfDay(w) + length() <= 12_000;
        }

        /** Lasts until the moon has left the sun, and never past dusk. */
        @Override public long ticksLeft(WorldWeather w) {
            return Math.min(length(), 12_000 - timeOfDay(w));
        }

        long length() {
            return 2 * partialTicks + totalTicks;
        }

        /** The share of the eclipse with the sun fully hidden. */
        double totality() {
            return totalTicks / (double) length();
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
    private boolean total;

    SolarEclipse(Type type, WeatherService service, WorldWeather weather, long durationTicks) {
        super(type, service, weather, null, 0, durationTicks);
        this.type = type;
        this.mobs = new EventMobs(type.mobs, new NamespacedKey("ucucraftweather", "eclipse_mob"),
            CreatureSpawnEvent.SpawnReason.CUSTOM, 0);
    }

    /** Where the moon is: −1 at first contact, 0 centred on the sun (totality), +1 at last contact. */
    double moon() {
        return moon(age / (double) Math.max(1, durationTicks), type.totality());
    }

    static double moon(double progress, double totality) {
        double half = (1 - totality) / 2, p = Math.clamp(progress, 0, 1);
        if (p < half) return -(1 - p / half);
        if (p > 1 - half) return (p - (1 - half)) / half;
        return 0;
    }

    /** Sky darkness 0..1 from how much of the sun is hidden: little until the last sliver, then night. */
    static double darkness(double moon) {
        double coverage = 1 - Math.min(1, Math.abs(moon));
        return coverage >= 1 ? 1 : PARTIAL_DARKNESS * Math.pow(coverage, 2.6);
    }

    double darkness() {
        return darkness(moon());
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

    @Override public void mapInfo(java.util.Map<String, Object> out) {
        out.put("moon", Math.round(moon() * 1000) / 1000.0);
    }

    @Override
    public SkyFx.Look sky(Player p) {
        double moon = moon();
        // A look too faint to change the sky while the moon only touches the sun, so the moon is drawn
        // from first contact and the sky darkens smoothly instead of jumping a step at the start.
        return Math.abs(moon) >= 1 ? null : new SkyFx.Look(SkyFx.Look.Kind.ECLIPSE, Math.max(0.01, darkness(moon)), moon);
    }

    @Override
    public int serverEclipseLevel() {
        double k = darkness();
        return k < 0.05 ? 0 : (int) Math.ceil(k * FxTimeline.ECLIPSE_LEVELS);
    }

    @Override
    protected void update(int ticks) {
        double k = darkness();
        boolean nowTotal = Math.ceil(k * FxTimeline.ECLIPSE_LEVELS) >= FxTimeline.TOTALITY;
        if (nowTotal != total) {
            total = nowTotal;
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
