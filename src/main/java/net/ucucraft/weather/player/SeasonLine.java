package net.ucucraft.weather.player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.ucucraft.weather.Lang;
import net.ucucraft.weather.WeatherPlugin;
import net.ucucraft.weather.integration.WorldEventsBridge;
import net.ucucraft.weather.model.Conditions;
import net.ucucraft.weather.util.ActionBars;
import org.bukkit.NamespacedKey;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/**
 * The line above the hotbar: "Season — weather", plus the name of any event running where the
 * player stands (weather events and world events such as the Blight), without a countdown.
 * It waits while another plugin's action bar message is showing (see {@link ActionBars}) and
 * while the debug HUD is on. Players turn it off and on with /climate hud; the choice is kept.
 */
public final class SeasonLine implements Runnable {
    private static final MiniMessage MM = MiniMessage.miniMessage();

    private final WeatherPlugin plugin;
    private final NamespacedKey key;
    private final WorldEventsBridge bridge;

    public SeasonLine(WeatherPlugin plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "hud");
        this.bridge = new WorldEventsBridge(plugin);
    }

    private ConfigurationSection config() {
        ConfigurationSection section = plugin.getConfig().getConfigurationSection("hud");
        return section != null ? section : plugin.getConfig().createSection("hud");
    }

    public boolean available() {
        return config().getBoolean("enabled", true);
    }

    public boolean shows(Player player) {
        Byte stored = player.getPersistentDataContainer().get(key, PersistentDataType.BYTE);
        return stored != null ? stored != 0 : config().getBoolean("default-on", true);
    }

    /** Sets or flips the player's choice and returns it. */
    public boolean toggle(Player player, Boolean on) {
        boolean show = on != null ? on : !shows(player);
        player.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) (show ? 1 : 0));
        if (!show && !ActionBars.busy(player)) player.sendActionBar(Component.empty());
        return show;
    }

    @Override
    public void run() {
        if (!available() || plugin.service() == null) return;
        List<WorldEventsBridge.Running> worldEvents = null;
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            boolean instrument = plugin.gear() != null && plugin.gear().instrument(player);
            if (!shows(player) && !instrument || plugin.players().debugging(player) || ActionBars.busy(player)) continue;
            var snap = plugin.players().last(player);
            if (snap == null) continue;
            if (worldEvents == null) worldEvents = bridge.running();
            player.sendActionBar(line(player, snap, worldEvents));
        }
    }

    private Component line(Player player, net.ucucraft.weather.world.Snapshot snap, List<WorldEventsBridge.Running> worldEvents) {
        Lang lang = Lang.get();
        var season = snap.date().season();
        var weather = Conditions.headline(snap.conditions());
        Component seasonName = Component.text(lang.season(season), color(config().getString("season-colors." + season.key())));
        TagResolver resolvers = TagResolver.resolver(
            Placeholder.component("season", seasonName),
            Placeholder.unparsed("weather", lang.name("condition", weather.key())),
            Placeholder.unparsed("day", String.valueOf(snap.date().dayOfSeason() + 1)),
            Placeholder.unparsed("days", String.valueOf(season.days())),
            Placeholder.unparsed("temperature", String.format(Locale.ROOT, "%.0f", snap.felt())));
        Component line = MM.deserialize(lang.raw("hud.line"), resolvers);

        var loc = player.getLocation();
        var events = new ArrayList<Component>();
        for (var event : plugin.service().events().active(player.getWorld())) {
            if (!event.covers(loc)) continue;
            events.add(event(lang.name("event", event.key())));
        }
        for (var event : worldEvents) {
            if (event.covers(loc)) events.add(event(lang.name("event", event.id(), event.label())));
        }
        Component separator = MM.deserialize(lang.raw("hud.separator"));
        if (plugin.gear() != null) events.addAll(0, plugin.gear().readings(player, snap));
        for (Component event : events) line = line.append(separator).append(event);
        return line;
    }

    private static Component event(String name) {
        return MM.deserialize(Lang.get().raw("hud.event-open"), Placeholder.unparsed("event", name));
    }

    private static TextColor color(String value) {
        if (value == null || value.isBlank()) return NamedTextColor.WHITE;
        TextColor hex = value.startsWith("#") ? TextColor.fromHexString(value) : null;
        if (hex != null) return hex;
        NamedTextColor named = NamedTextColor.NAMES.value(value.toLowerCase(Locale.ROOT));
        return named != null ? named : NamedTextColor.WHITE;
    }
}
