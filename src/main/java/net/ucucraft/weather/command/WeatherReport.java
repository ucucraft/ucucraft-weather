package net.ucucraft.weather.command;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import net.ucucraft.weather.Lang;
import net.ucucraft.weather.Settings;
import net.ucucraft.weather.WeatherPlugin;
import net.ucucraft.weather.model.Calendar;
import net.ucucraft.weather.model.Conditions;
import net.ucucraft.weather.model.DailyWeather;
import net.ucucraft.weather.model.Vec;
import net.ucucraft.weather.util.Durations;
import net.ucucraft.weather.world.WorldWeather;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

/** One reading supplies the screen and the standalone Paper dialog. */
record WeatherReport(String region, String season, int day, int days, String headlineKey, String headline, String conditions,
                     double felt, boolean exposed, String wind, double strength, double precipitation,
                     double clouds, String visibility, List<String> events, List<String> effects,
                     List<Outlook> forecast, List<Entry> guide) {
    record Entry(String name, String value) {}
    record Outlook(String season, int day, DailyWeather weather) {
        String key() { return weather.name().toLowerCase(Locale.ROOT); }
        String name() { return Lang.get().name("outlook", key()); }
    }

    static WeatherReport read(WeatherPlugin plugin, Player p, WorldWeather w) {
        var service = plugin.service();
        var settings = service.settings();
        var loc = p.getLocation();
        var snap = service.snapshot(w, loc, true);
        var date = snap.date();
        var fog = plugin.players().lastFog(p);
        var lang = Lang.get();
        String visibility = fog == null || fog.density() < .03 ? lang.text("ui.visibility-clear")
            : lang.name("fog", fog.profile()) + " · " + percent(fog.density());
        List<String> effects = List.of();
        if (settings.effects.enabled() && p.getGameMode() != GameMode.CREATIVE && p.getGameMode() != GameMode.SPECTATOR)
            effects = settings.effects.rules().stream().filter(r -> r.matches(snap.conditions(), snap.exposed(), snap.felt()))
                .map(WeatherReport::effects).filter(name -> !name.isBlank()).toList();
        var active = service.events().active(w.world).stream().filter(e -> e.covers(loc))
            .map(e -> lang.name("event", e.key()) + " (" + Durations.format(e.remainingTicks() * 50) + ")").toList();
        var wind = snap.weather().wind();
        String region = snap.local().region();
        var forecast = settings.dailyWeather ? forecast(settings.calendar, date.day(), w.world.getSeed(),
            DailyWeather.region(region, loc.getBlockX(), loc.getBlockZ()), settings.climate.region(region).wetness()) : List.<Outlook>of();
        String headline = Conditions.headline(snap.conditions()).key();
        return new WeatherReport(region == null ? lang.belt(snap.local().belt()) : Lang.label(region),
            lang.season(date.season()), date.dayOfSeason()+1, date.season().days(),
            headline, lang.name("condition", headline),
            names("condition", snap.conditions().stream().map(Conditions::key).toList()), snap.felt(), snap.exposed(),
            wind.length() < .005 ? lang.text("ui.wind-calm")
                : lang.text("ui.wind-from", "direction", lang.name("compass", Vec.compass(wind.heading()+180))), wind.length(),
            snap.weather().precipitation(), snap.weather().cloud(), visibility, active, effects, forecast, guide(plugin));
    }

    // The absolute calendar day already includes admin offsets. Resolve each season independently.
    static List<Outlook> forecast(Calendar calendar, long today, long seed, String region, double wetness) {
        var days = new ArrayList<Outlook>();
        for (int i = 0; i < 4; i++) {
            var date = calendar.date(0, today+i);
            days.add(new Outlook(Lang.get().season(date.season()), date.dayOfSeason()+1,
                DailyWeather.forecast(seed, date.day(), region, date.season().key(), wetness)));
        }
        return List.copyOf(days);
    }

    String degrees() { return String.format(Locale.ROOT, "%.1f °C", felt); }
    String cover() { return Lang.get().text(exposed ? "ui.open-sky" : "ui.sheltered"); }
    String date() { return Lang.get().text("ui.date", "season", season, "day", String.valueOf(day), "days", String.valueOf(days)); }
    String today() { return forecast.getFirst().name(); }
    /** The whole forecast on one line, for the dialog. */
    String outlook() {
        return Lang.get().text("ui.outlook-line", "today", today(), "next", forecast.stream().skip(1)
            .map(d -> d.name().toLowerCase(Locale.ROOT)).collect(Collectors.joining(", ")));
    }
    static String percent(double value) { return Math.round(100 * value) + "%"; }

    List<Entry> summary() {
        var rows = new ArrayList<Entry>();
        rows.add(new Entry(date(), region));
        if (!forecast.isEmpty()) rows.add(new Entry(Lang.get().text("ui.regional-outlook"), outlook()));
        rows.addAll(details());
        return rows;
    }

    List<Entry> details() {
        var lang = Lang.get();
        String none = lang.text("ui.none");
        return List.of(new Entry(lang.text("ui.events-here"), events.isEmpty() ? none : String.join(", ", events)),
            new Entry(lang.text("ui.climate-effects"), effects.isEmpty() ? none : String.join(" · ", effects)),
            new Entry(lang.text("ui.current-conditions"), conditions),
            new Entry(lang.text("ui.exposure"), lang.text("ui.exposure-value", "cover", cover(), "temperature", degrees())),
            new Entry(lang.text("ui.wind"), lang.text("ui.wind-value", "wind", wind, "strength", percent(strength))),
            new Entry(lang.text("ui.visibility"), visibility));
    }

    private static List<Entry> guide(WeatherPlugin plugin) {
        var rows = new ArrayList<Entry>();
        var service = plugin.service();
        var settings = service.settings();
        var lang = Lang.get();
        rows.add(new Entry(lang.text("ui.guide.systems"), names("system", settings.systemTypes.stream().map(t -> t.key()).toList())));
        rows.add(new Entry(lang.text("ui.guide.events"), names("event", service.events().types().stream().filter(t -> t.enabled).map(t -> t.key).toList())));
        if (settings.greenhouses) rows.add(new Entry(lang.text("ui.guide.greenhouse"), lang.text("ui.guide.greenhouse-tip")));
        if (service.events().types().stream().anyMatch(t -> t.enabled && t.key.equals("earthquake")))
            rows.add(new Entry(lang.text("ui.guide.earthquakes"), lang.text("ui.guide.earthquakes-tip")));
        if (settings.effects.enabled()) {
            rows.add(new Entry(lang.text("ui.guide.slippery"), lang.text("ui.guide.slippery-tip")));
            for (var rule : settings.effects.rules()) {
                String when = names("condition", rule.when().stream().map(Conditions::key).toList());
                if (rule.exposed() != null) when = lang.text(rule.exposed() ? "ui.guide.outdoors" : "ui.guide.under-cover", "conditions", when);
                if (rule.feltBelow() < Double.POSITIVE_INFINITY)
                    when = lang.text("ui.guide.felt-below", "conditions", when, "degrees", String.format(java.util.Locale.ROOT, "%.0f", rule.feltBelow()));
                rows.add(new Entry(when, effects(rule)));
            }
            if (settings.effects.windSpeed().enabled()) rows.add(new Entry(lang.text("ui.guide.wind"), lang.text("ui.guide.wind-tip")));
        } else rows.add(new Entry(lang.text("ui.climate-effects"), lang.text("ui.disabled")));
        return List.copyOf(rows);
    }

    private static String effects(Settings.Rule rule) {
        var labels = new ArrayList<String>();
        var lang = Lang.get();
        for (var effect : rule.effects()) labels.add(lang.name("effect", effect.type().getKey().getKey()) + " " + (effect.amplifier() + 1));
        if (rule.freezeTicks() > 0) labels.add(lang.text("ui.freezing"));
        if (rule.exhaustion() > 0) labels.add(lang.text("ui.exhaustion"));
        return String.join(" · ", labels);
    }

    private static String names(String category, List<String> keys) {
        var lang = Lang.get();
        return keys.stream().map(key -> lang.name(category, key)).collect(Collectors.joining(", "));
    }

}
