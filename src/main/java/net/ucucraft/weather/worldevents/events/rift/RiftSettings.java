package net.ucucraft.weather.worldevents.events.rift;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;

/** The {@code settings} of a {@code nether-rift} event. */
public record RiftSettings(
        String world,
        String nether,
        boolean banPlayerPortals,
        int minDistance,
        int maxDistance,
        int attempts,
        int claimMarginChunks,
        int hintRadius,
        boolean killOnClose,
        boolean rescueOnRestart,
        int bossbarRadius,
        List<Integer> warnings,
        boolean beam) {

    public static RiftSettings parse(ConfigurationSection section) {
        ConfigurationSection s = section != null ? section : new MemoryConfiguration();
        int min = Math.max(0, s.getInt("min-distance", 400));
        int max = Math.max(min + 16, s.getInt("max-distance", 3000));
        List<Integer> warnings = new ArrayList<>();
        for (Object raw : s.getList("warnings", List.of(300, 60, 30, 10))) {
            try {
                int seconds = Integer.parseInt(String.valueOf(raw).trim());
                if (seconds > 0 && !warnings.contains(seconds)) warnings.add(seconds);
            } catch (NumberFormatException ignored) {
                // A typo in one entry should not drop the others.
            }
        }
        warnings.sort(Comparator.reverseOrder());
        return new RiftSettings(
                s.getString("world", ""),
                s.getString("nether", ""),
                s.getBoolean("ban-player-portals", true),
                min, max,
                Math.max(1, s.getInt("attempts", 48)),
                Math.max(0, s.getInt("claim-margin-chunks", 4)),
                Math.max(0, s.getInt("hint-radius", 0)),
                s.getBoolean("kill-on-close", true),
                s.getBoolean("rescue-on-restart", true),
                Math.max(0, s.getInt("bossbar-radius", 48)),
                List.copyOf(warnings),
                s.getBoolean("beam", true));
    }
}
