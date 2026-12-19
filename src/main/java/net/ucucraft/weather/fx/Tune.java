package net.ucucraft.weather.fx;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Supplier;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.scheduler.BukkitTask;

/**
 * A short song played on note block sounds, so it needs no resource pack. Each track names a note
 * block instrument (harp, bass, basedrum, snare, hat, bit, pling, bell, xylophone, cow_bell...;
 * a trailing digit allows two tracks on one instrument) and lists one token per step: a note from
 * F#3 to F#5 such as {@code A4}, {@code C#5} or {@code Bb4}, {@code x} for a drum hit at the
 * instrument's own pitch, or {@code .} for silence. {@code |} between bars is ignored. Players hear
 * it on the music slider (records).
 */
public final class Tune {
    /** One sound at one step. */
    public record Note(int step, String sound, float pitch) {}

    private final List<Note> notes;
    private final int steps, ticksPerStep;

    private Tune(List<Note> notes, int steps, int ticksPerStep) {
        this.notes = List.copyOf(notes);
        this.steps = steps;
        this.ticksPerStep = ticksPerStep;
    }

    public static Tune of(int ticksPerStep, Map<String, String> tracks) {
        var notes = new ArrayList<Note>();
        int steps = 0;
        for (var track : tracks.entrySet()) {
            String instrument = track.getKey().replaceAll("\\d+$", "");
            String sound = "minecraft:block.note_block." + instrument;
            int step = 0;
            for (String token : track.getValue().trim().split("\\s+")) {
                if (token.equals("|")) continue;
                if (!token.equals(".")) notes.add(new Note(step, sound, pitch(token)));
                step++;
            }
            steps = Math.max(steps, step);
        }
        notes.sort(java.util.Comparator.comparingInt(Note::step));
        return new Tune(notes, steps, Math.max(1, ticksPerStep));
    }

    /** Note block pitch for a token: F#3 is 0.5, F#4 is 1, F#5 is 2; {@code x} is 1. */
    static float pitch(String token) {
        if (token.equalsIgnoreCase("x")) return 1;
        String t = token.toUpperCase(Locale.ROOT);
        int semitone = switch (t.charAt(0)) {
            case 'C' -> 0; case 'D' -> 2; case 'E' -> 4; case 'F' -> 5; case 'G' -> 7; case 'A' -> 9; case 'B' -> 11;
            default -> throw new IllegalArgumentException("not a note: " + token);
        };
        int i = 1;
        if (t.length() > 2 && (t.charAt(1) == '#' || t.charAt(1) == 'B')) {
            semitone += t.charAt(1) == '#' ? 1 : -1;
            i = 2;
        }
        int octave = Integer.parseInt(t.substring(i));
        int clicks = Math.clamp((octave + 1) * 12 + semitone - 54, 0, 24);
        return (float) Math.pow(2, (clicks - 12) / 12.0);
    }

    public List<Note> notes() {
        return notes;
    }

    /** Length of one pass in ticks. */
    public int ticks() {
        return steps * ticksPerStep;
    }

    /**
     * Plays the tune {@code passes} times (0 or less: until cancelled) to whoever the supplier names
     * at each step, at their own position. Cancel the returned task to stop it.
     */
    public BukkitTask play(Plugin plugin, Supplier<? extends Collection<Player>> listeners, int passes, float volume) {
        return new BukkitRunnable() {
            int tick, index;
            Collection<Player> heard = List.of();

            @Override public void run() {
                if (steps == 0) { cancel(); return; }
                int pass = tick / (steps * ticksPerStep);
                if (passes > 0 && pass >= passes) { cancel(); return; }
                int inPass = tick % (steps * ticksPerStep);
                if (inPass == 0) index = 0;
                if (inPass % ticksPerStep == 0) {
                    int step = inPass / ticksPerStep;
                    if (step % 4 == 0) heard = listeners.get();
                    while (index < notes.size() && notes.get(index).step() == step) {
                        Note n = notes.get(index++);
                        for (Player p : heard) if (p.isOnline()) p.playSound(p.getLocation(), n.sound(), SoundCategory.RECORDS, volume, n.pitch());
                    }
                }
                tick++;
            }
        }.runTaskTimer(plugin, 1, 1);
    }
}
