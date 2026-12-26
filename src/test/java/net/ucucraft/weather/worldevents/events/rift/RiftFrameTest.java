package net.ucucraft.weather.worldevents.events.rift;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class RiftFrameTest {

    @Test
    void partsNeverOverlapAndTheTearHangsInClearAir() {
        for (boolean alongX : new boolean[]{true, false}) {
            RiftFrame f = new RiftFrame(10, 64, -20, alongX);
            assertEquals(6, f.opening().size());
            assertEquals(80, f.clearance().size());
            assertEquals(20, f.floor().size());
            Set<RiftFrame.Pos> all = new HashSet<>(f.all());
            assertEquals(f.all().size(), all.size(), "a block is written twice");
            assertTrue(f.clearance().containsAll(f.opening()));
            Set<RiftFrame.Pos> shell = new HashSet<>(f.shell());
            shell.retainAll(all);
            assertTrue(shell.isEmpty(), "the shell reaches inside the rift");
        }
    }

    @Test
    void landingIsOnTheFloorInFrontOfTheTearAndOutsideIt() {
        for (boolean alongX : new boolean[]{true, false}) {
            RiftFrame f = new RiftFrame(100, 64, 200, alongX);
            double[] l = f.landing();
            int bx = (int) Math.floor(l[0]), by = (int) Math.floor(l[1]), bz = (int) Math.floor(l[2]);
            assertEquals(65, by);
            assertFalse(f.touches(l[0], l[1], l[2]), "landing inside the tear would send the player straight back");
            assertTrue(f.clearance().contains(new RiftFrame.Pos(bx, by, bz)));
            assertTrue(f.floor().contains(new RiftFrame.Pos(bx, by - 1, bz)));
        }
    }

    @Test
    void walkingThroughTheTearTouchesIt() {
        for (boolean alongX : new boolean[]{true, false}) {
            RiftFrame f = new RiftFrame(-5, 30, 7, alongX);
            for (RiftFrame.Pos p : f.opening()) assertTrue(f.touches(p.x() + .5, p.y(), p.z() + .5));
            double[] beside = f.point(0, 1, 1.8), under = f.point(0, 0, 0), middle = f.point(0, 1, 0);
            assertTrue(f.touches(middle[0], middle[1], middle[2]));
            assertFalse(f.touches(beside[0], beside[1], beside[2]));
            assertFalse(f.touches(under[0], under[1], under[2]));
        }
    }

    @Test
    void crystalGateLeavesTheWayInClear() {
        for (RiftShape.Size size : RiftShape.Size.values()) {
            for (boolean alongX : new boolean[]{true, false}) {
                RiftFrame f = new RiftFrame(10, 64, -20, alongX);
                RiftShape shape = RiftShape.of(f, size, (x, z) -> 64, new java.util.Random(3));
                for (RiftFrame.Pos p : f.clearance()) {
                    var m = shape.blocks().get(p);
                    assertTrue(m == null || m == org.bukkit.Material.AIR || m == org.bukkit.Material.LIGHT, p + " " + m);
                }
                int top = shape.blocks().keySet().stream().mapToInt(RiftFrame.Pos::y).max().orElse(0) - 64;
                assertEquals(size.height, top, 1);
                assertTrue(RiftShape.width(size, 1) > 1, "too narrow to walk into");
                double[] middle = f.point(0, 1, 0);
                assertTrue(f.touches(middle[0], middle[1], middle[2]));
            }
        }
    }

    @Test
    void crystalsSkipColumnsWithoutGround() {
        RiftFrame f = new RiftFrame(0, 64, 0, true);
        RiftShape shape = RiftShape.of(f, RiftShape.Size.GIANT, (x, z) -> RiftShape.NO_GROUND, new java.util.Random(3));
        assertFalse(shape.blocks().containsValue(org.bukkit.Material.PURPLE_STAINED_GLASS));
        assertTrue(shape.blocks().containsValue(org.bukkit.Material.CRYING_OBSIDIAN));
    }

    @Test
    void settingsReadWarningsAndClampDistances() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("min-distance", 500);
        yaml.set("max-distance", 100);
        yaml.set("warnings", List.of(10, "x", 300, 60, 10));
        RiftSettings s = RiftSettings.parse(yaml);
        assertEquals(List.of(300, 60, 10), s.warnings());
        assertEquals(List.of(600, 300, 60), s.notices(), "a config without the key still gives notice");
        assertTrue(s.maxDistance() > s.minDistance());
        assertTrue(RiftSettings.parse(null).banPlayerPortals());
    }
}
