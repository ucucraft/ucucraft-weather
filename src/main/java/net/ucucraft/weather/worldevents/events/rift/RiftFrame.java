package net.ucucraft.weather.worldevents.events.rift;

import java.util.ArrayList;
import java.util.List;

/**
 * The shape of one rift portal, pure geometry: an obsidian frame four blocks wide and five tall
 * around a two by three portal, two clear blocks on each side and a floor under them.
 * {@code (x, y, z)} is the bottom frame block left of the portal; the portal runs along X when
 * {@code alongX}, otherwise along Z.
 */
public record RiftFrame(int x, int y, int z, boolean alongX) {

    public record Pos(int x, int y, int z) { }

    /** A block at {@code along} blocks along the portal, {@code up} above the bottom row and {@code across} out from its plane. */
    public Pos at(int along, int up, int across) {
        return alongX ? new Pos(x + along, y + up, z + across) : new Pos(x + across, y + up, z + along);
    }

    public List<Pos> frame() {
        List<Pos> out = new ArrayList<>();
        for (int along = -1; along <= 2; along++) {
            out.add(at(along, 0, 0));
            out.add(at(along, 4, 0));
        }
        for (int up = 1; up <= 3; up++) {
            out.add(at(-1, up, 0));
            out.add(at(2, up, 0));
        }
        return out;
    }

    public List<Pos> portal() {
        List<Pos> out = new ArrayList<>();
        for (int along = 0; along <= 1; along++) {
            for (int up = 1; up <= 3; up++) out.add(at(along, up, 0));
        }
        return out;
    }

    /** Air in front of and behind the portal, so it can be walked into from either side. */
    public List<Pos> clearance() {
        List<Pos> out = new ArrayList<>();
        for (int across : new int[]{-2, -1, 1, 2}) {
            for (int along = -1; along <= 2; along++) {
                for (int up = 1; up <= 4; up++) out.add(at(along, up, across));
            }
        }
        return out;
    }

    /** The ground under the clearance. */
    public List<Pos> floor() {
        List<Pos> out = new ArrayList<>();
        for (int across : new int[]{-2, -1, 1, 2}) {
            for (int along = -1; along <= 2; along++) out.add(at(along, 0, across));
        }
        return out;
    }

    /** Every block the rift writes. */
    public List<Pos> all() {
        List<Pos> out = new ArrayList<>(floor());
        out.addAll(clearance());
        out.addAll(frame());
        out.addAll(portal());
        return out;
    }

    /** The {@code (x, z)} columns the rift stands on. */
    public List<Pos> footprint() {
        List<Pos> out = new ArrayList<>();
        for (int across = -2; across <= 2; across++) {
            for (int along = -1; along <= 2; along++) out.add(at(along, 0, across));
        }
        return out;
    }

    /** Everything one block around the rift, where lava could flow in. */
    public List<Pos> shell() {
        List<Pos> out = new ArrayList<>();
        for (int across = -3; across <= 3; across++) {
            for (int along = -2; along <= 3; along++) {
                for (int up = -1; up <= 5; up++) {
                    boolean inside = across >= -2 && across <= 2 && along >= -1 && along <= 2 && up >= 0 && up <= 4;
                    if (!inside) out.add(at(along, up, across));
                }
            }
        }
        return out;
    }

    /** Where a traveller arrives: in front of the portal, two blocks out, facing away from it. */
    public double[] landing() {
        if (alongX) return new double[]{x + 1.0, y + 1, z + 2.5, 0f};
        return new double[]{x + 2.5, y + 1, z + 1.0, -90f};
    }

    /** The middle of the portal, for messages and the map. */
    public Pos centre() {
        return at(1, 2, 0);
    }

    /** Whether a block position is inside the portal or its frame, give or take a block across. */
    public boolean inside(int bx, int by, int bz) {
        int along = alongX ? bx - x : bz - z;
        int across = alongX ? bz - z : bx - x;
        int up = by - y;
        return along >= -1 && along <= 2 && up >= 0 && up <= 4 && across >= -1 && across <= 1;
    }
}
