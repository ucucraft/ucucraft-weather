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
    void partsHaveTheVanillaPortalSizesAndNeverOverlap() {
        for (boolean alongX : new boolean[]{true, false}) {
            RiftFrame f = new RiftFrame(10, 64, -20, alongX);
            assertEquals(14, f.frame().size());
            assertEquals(6, f.portal().size());
            assertEquals(64, f.clearance().size());
            assertEquals(16, f.floor().size());
            Set<RiftFrame.Pos> all = new HashSet<>(f.all());
            assertEquals(f.all().size(), all.size(), "a block is written twice");
            Set<RiftFrame.Pos> shell = new HashSet<>(f.shell());
            shell.retainAll(all);
            assertTrue(shell.isEmpty(), "the shell reaches inside the rift");
        }
    }

    @Test
    void portalRunsAlongItsAxis() {
        RiftFrame x = new RiftFrame(0, 70, 0, true);
        assertTrue(x.portal().stream().allMatch(p -> p.z() == 0));
        assertEquals(Set.of(0, 1), x.portal().stream().map(RiftFrame.Pos::x).collect(java.util.stream.Collectors.toSet()));
        RiftFrame z = new RiftFrame(0, 70, 0, false);
        assertTrue(z.portal().stream().allMatch(p -> p.x() == 0));
    }

    @Test
    void landingIsOnTheFloorInFrontOfThePortalAndOutsideIt() {
        for (boolean alongX : new boolean[]{true, false}) {
            RiftFrame f = new RiftFrame(100, 64, 200, alongX);
            double[] l = f.landing();
            int bx = (int) Math.floor(l[0]), by = (int) Math.floor(l[1]), bz = (int) Math.floor(l[2]);
            assertEquals(65, by);
            assertFalse(f.inside(bx, by, bz), "landing inside the portal would send the player straight back");
            assertTrue(f.clearance().contains(new RiftFrame.Pos(bx, by, bz)));
            assertTrue(f.floor().contains(new RiftFrame.Pos(bx, by - 1, bz)));
        }
    }

    @Test
    void insideCoversThePortalBlocks() {
        RiftFrame f = new RiftFrame(-5, 30, 7, false);
        for (RiftFrame.Pos p : f.portal()) assertTrue(f.inside(p.x(), p.y(), p.z()));
        assertFalse(f.inside(-5, 30, 20));
    }

    @Test
    void settingsReadWarningsAndClampDistances() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("min-distance", 500);
        yaml.set("max-distance", 100);
        yaml.set("warnings", List.of(10, "x", 300, 60, 10));
        RiftSettings s = RiftSettings.parse(yaml);
        assertEquals(List.of(300, 60, 10), s.warnings());
        assertTrue(s.maxDistance() > s.minDistance());
        assertTrue(RiftSettings.parse(null).banPlayerPortals());
    }
}
