package net.ucucraft.weather.events;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** How dark the sky gets over an eclipse. */
class SkyEventsTest {
    @Test
    void theEclipseIsDarkFromStartToEnd() {
        long length = 6600;
        assertEquals(0, SolarEclipse.darkness(0, length), 1e-9);
        assertEquals(0, SolarEclipse.darkness(length, length), 1e-9);
        for (long age = SolarEclipse.FADE; age <= length - SolarEclipse.FADE; age += 20)
            assertEquals(1, SolarEclipse.darkness(age, length), 1e-9, "night-dark at tick " + age);
        assertTrue(SolarEclipse.FADE <= 60, "the sky falls dark in seconds, not minutes");
        assertEquals(SolarEclipse.darkness(10, length), SolarEclipse.darkness(length - 10, length), 1e-9, "symmetric");
        assertEquals(0, SolarEclipse.darkness(length + 40, length), 1e-9, "never negative past the end");
    }
}
