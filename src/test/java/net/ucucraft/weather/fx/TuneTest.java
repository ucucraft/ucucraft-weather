package net.ucucraft.weather.fx;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import org.junit.jupiter.api.Test;

class TuneTest {
    @Test
    void notesMapToNoteBlockPitches() {
        assertEquals(0.5f, Tune.pitch("F#3"), 1e-6);
        assertEquals(1f, Tune.pitch("F#4"), 1e-6);
        assertEquals(2f, Tune.pitch("F#5"), 1e-6);
        assertEquals(Tune.pitch("A#4"), Tune.pitch("Bb4"), 1e-6);
        assertEquals(1f, Tune.pitch("x"), 1e-6);
    }

    @Test
    void restsKeepTime() {
        Tune t = Tune.of(2, Map.of("harp", "A4 . . C5 | . E5", "basedrum", "x . x"));
        assertEquals(12, t.ticks(), "six steps of two ticks");
        assertEquals(5, t.notes().size());
        assertEquals(0, t.notes().getFirst().step());
    }
}
