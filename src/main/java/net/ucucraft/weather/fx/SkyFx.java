package net.ucucraft.weather.fx;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.ucucraft.weather.world.FogChoice;
import org.bukkit.entity.Player;

/**
 * Shows each player their fog or event sky by moving their clock into the matching timeline
 * slot (see {@link FxTimeline}). Only sends a time packet when the slot changes.
 */
public final class SkyFx {
    /** An event's sky at a player, strength 0..1. Kinds are in priority order. */
    public record Look(Kind kind, double strength) {
        public enum Kind { ECLIPSE, BLOOD_MOON, AURORA }
    }

    private final FxTimeline.Layout layout;
    private final Map<UUID, Integer> slots = new HashMap<>();
    private boolean fogEnabled = true, skyEnabled = true;

    /** @param layout the layout the server loaded, or null when the data pack is missing */
    public SkyFx(FxTimeline.Layout layout) {
        this.layout = layout;
    }

    public void configure(boolean fog, boolean sky) {
        fogEnabled = fog;
        skyEnabled = sky;
    }

    public boolean active() {
        return layout != null;
    }

    public FxTimeline.Layout layout() {
        return layout;
    }

    /** The slot chosen for a fog and an event look, or −1 for the plain sky. Pure: used by tests. */
    public int choose(FogChoice fog, Look look) {
        if (layout == null) return -1;
        int fogLevel = fogEnabled && fog != null && fog.profile() != null ? layout.fogLevel(fog.density()) : 0;
        int fogSlot = fogLevel > 0 ? layout.fogSlot(fog.profile(), fogLevel) : -1;
        if (skyEnabled && look != null && look.strength() > 0.02) {
            if (look.kind() == Look.Kind.ECLIPSE)
                return layout.eclipseSlot((int) Math.ceil(look.strength() * FxTimeline.ECLIPSE_LEVELS));
            if (look.kind() == Look.Kind.BLOOD_MOON && (fogSlot < 0 || look.strength() > fog.density()))
                return layout.bloodSlot((int) Math.ceil(look.strength() * FxTimeline.BLOOD_LEVELS));
            if (look.kind() == Look.Kind.AURORA && (fogSlot < 0 || look.strength() > fog.density()))
                return layout.auroraSlot((int) Math.ceil(look.strength() * FxTimeline.AURORA_LEVELS));
        }
        return fogSlot;
    }

    public void apply(Player p, FogChoice fog, Look look) {
        int slot = choose(fog, look);
        Integer current = slots.get(p.getUniqueId());
        if (slot < 0) {
            if (current != null) clear(p);
            return;
        }
        long full = p.getWorld().getFullTime();
        long offset = FxTimeline.clientTime(full, slot) - full;
        if (current == null || current != slot || !p.isPlayerTimeRelative() || p.getPlayerTimeOffset() != offset) {
            p.setPlayerTime(offset, true);
            slots.put(p.getUniqueId(), slot);
        }
    }

    public Integer slot(Player p) {
        return slots.get(p.getUniqueId());
    }

    public void clear(Player p) {
        if (slots.remove(p.getUniqueId()) != null) p.resetPlayerTime();
    }

    public void forget(UUID id) {
        slots.remove(id);
    }

    public void clearAll(Iterable<? extends Player> players) {
        for (Player p : players) clear(p);
        slots.clear();
    }
}
