package net.ucucraft.weather.events;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.bukkit.util.Vector;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;

class MeteorShowerTest {
    /** The client draws a unit block from its corner, so its middle must land on the flight path at any angle. */
    @Test
    void aTurnedMeteorStaysOnItsPath() {
        for (float turn = 0; turn < 3; turn += .3f) {
            var t = MeteorShower.centred(new Vector(5, 60, -8), 3.1f, new Quaternionf().rotateXYZ(turn, turn / 2, turn / 4));
            var middle = new Matrix4f().translate(t.getTranslation()).rotate(t.getLeftRotation()).scale(t.getScale())
                .rotate(t.getRightRotation()).transformPosition(new Vector3f(.5f));
            assertEquals(0, middle.distance(5, 60, -8), 1e-3);
        }
    }
}
