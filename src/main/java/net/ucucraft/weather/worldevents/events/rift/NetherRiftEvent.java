package net.ucucraft.weather.worldevents.events.rift;

import java.util.List;

import net.ucucraft.weather.worldevents.event.EventTrigger;
import net.ucucraft.weather.worldevents.event.StopReason;
import net.ucucraft.weather.worldevents.event.WorldEvent;
import net.ucucraft.weather.worldevents.event.WorldEventContext;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;

/**
 * A rift to the Nether that opens somewhere in the wilderness for the event's duration, the only way
 * into the Nether and back. Thin dispatcher over {@link RiftService}, which lives as long as the
 * plugin so a {@code /worldevent reload} never loses an open rift's blocks.
 */
public final class NetherRiftEvent extends WorldEvent {

    private final RiftService service;

    public NetherRiftEvent(String id, WorldEventContext context, ConfigurationSection config, RiftService service) {
        super(id, context, config);
        this.service = service;
    }

    @Override
    protected boolean canStart(EventTrigger trigger) {
        return service.prepare(this, RiftSettings.parse(settings()), trigger);
    }

    @Override
    protected void onUpcoming(java.time.Duration left) {
        service.upcoming(this, RiftSettings.parse(settings()), left);
    }

    @Override
    protected void onStart(EventTrigger trigger) {
        service.open(this);
    }

    @Override
    protected void onTick() {
        service.tick(this);
    }

    @Override
    protected void onStop(StopReason reason) {
        service.close(reason);
    }

    @Override
    public List<Location> mapBounds() {
        return running() ? service.mapBounds() : List.of();
    }

    @Override
    protected void sendJoinDetails(Player player) {
        service.sendLocation(player);
    }
}
