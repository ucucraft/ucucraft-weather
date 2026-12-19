package net.ucucraft.weather.events;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Map;
import net.ucucraft.weather.fx.Tune;
import org.junit.jupiter.api.Test;

class SandstormTest {
    @Test
    void everyTrackOfTheTuneIsEightBars() {
        Sandstorm.DUNE_RUSH_TRACKS.forEach((track, notes) ->
            assertEquals(8 * 16 * 2, Tune.of(2, Map.of(track, notes)).ticks(), track));
    }
}
