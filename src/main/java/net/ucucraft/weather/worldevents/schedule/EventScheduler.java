package net.ucucraft.weather.worldevents.schedule;

import java.io.File;
import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.logging.Logger;

import net.ucucraft.weather.worldevents.event.EventTrigger;
import net.ucucraft.weather.worldevents.event.WorldEventManager;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Tracks the next run time of every event. Pending runs are kept in a file, so a restart neither
 * loses a planned run nor starts an interval over.
 */
public final class EventScheduler {

    private final WorldEventManager manager;
    private final Map<String, EventSchedule> schedules = new LinkedHashMap<>();
    private final Map<String, Instant> pending = new LinkedHashMap<>();
    /** A run missed by less than this while the server was down starts a minute after it is back. */
    private static final Duration LATE = Duration.ofHours(1);
    private final File file;
    private final Logger logger;

    public EventScheduler(WorldEventManager manager, File file, Logger logger) {
        this.manager = manager;
        this.file = file;
        this.logger = logger;
    }

    /** Takes over the saved run of every event whose schedule is still the one it was saved with. */
    public void restore() {
        YamlConfiguration saved = YamlConfiguration.loadConfiguration(file);
        Instant now = Instant.now();
        for (String id : schedules.keySet()) {
            String at = saved.getString(id + ".next");
            if (at == null || !schedule(id).describe().equals(saved.getString(id + ".schedule"))) {
                continue;
            }
            try {
                Instant next = Instant.parse(at);
                if (next.isAfter(now)) {
                    pending.put(id, next);
                } else if (next.isAfter(now.minus(LATE))) {
                    pending.put(id, now.plusSeconds(60));
                } else {
                    logger.info("The run of " + id + " planned for " + at + " was missed while the server was down.");
                }
            } catch (DateTimeParseException e) {
                logger.warning("Bad time for " + id + " in " + file + ": " + at);
            }
        }
        save();
    }

    public void save() {
        YamlConfiguration out = new YamlConfiguration();
        pending.forEach((id, at) -> {
            out.set(id + ".next", at.toString());
            out.set(id + ".schedule", schedule(id).describe());
        });
        try {
            out.save(file);
        } catch (IOException e) {
            logger.warning("Could not save " + file + ": " + e.getMessage());
        }
    }

    public void install(String id, EventSchedule schedule) {
        schedules.put(id, schedule);
        pending.remove(id);
        advance(id, Instant.now());
    }

    public void clear() {
        schedules.clear();
        pending.clear();
    }

    public EventSchedule schedule(String id) {
        return schedules.getOrDefault(id, EventSchedule.NONE);
    }

    public Optional<Instant> nextRun(String id) {
        return Optional.ofNullable(pending.get(id));
    }

    /** Overrides the next run time; the schedule resumes normally afterwards. */
    public void scheduleAt(String id, Instant at) {
        pending.put(id, at);
        save();
    }

    /** Skips the pending run and rolls forward to the one after it. */
    public boolean cancel(String id) {
        Instant cancelled = pending.remove(id);
        if (cancelled == null) {
            return false;
        }
        advance(id, cancelled);
        save();
        return true;
    }

    public void reschedule(String id) {
        pending.remove(id);
        advance(id, Instant.now());
        save();
    }

    public void tick() {
        Instant now = Instant.now();
        List<String> due = pending.entrySet().stream()
                .filter(entry -> !entry.getValue().isAfter(now))
                .map(Map.Entry::getKey)
                .toList();

        for (String id : due) {
            Instant planned = pending.remove(id);
            manager.start(id, EventTrigger.SCHEDULE);
            advance(id, planned);
        }
        if (!due.isEmpty()) {
            save();
        }
    }

    private void advance(String id, Instant from) {
        EventSchedule schedule = schedules.get(id);
        if (schedule == null) {
            return;
        }
        Instant now = Instant.now();
        Optional<Instant> next = schedule.nextRun(from);
        if (next.isPresent() && !next.get().isAfter(now)) {
            next = schedule.nextRun(now);
        }
        next.ifPresent(instant -> pending.put(id, instant));
    }
}
