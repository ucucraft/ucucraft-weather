package net.ucucraft.weather.worldevents.events.rift;

import java.util.ArrayList;
import java.util.List;

/**
 * The shape of one end of the rift, pure geometry: the foot of a tear in the air that
 * players walk through, with clear air around it and a floor under it. The tear itself
 * is only light ({@link RiftLight}). {@code (x, y, z)} is the floor block under its left half; the
 * tear runs along X when {@code alongX}, otherwise along Z.
 */
public record RiftFrame(int x, int y, int z, boolean alongX) {

    public record Pos(int x, int y, int z) { }

    /** A block at {@code along} blocks along the tear, {@code up} above the floor and {@code across} out from its plane. */
    public Pos at(int along, int up, int across) {
        return alongX ? new Pos(x + along, y + up, z + across) : new Pos(x + across, y + up, z + along);
    }

    /** The same for a point: {@code along} and {@code across} count from the middle of the tear. */
    public double[] point(double along, double up, double across) {
        return alongX ? new double[]{x + 1 + along, y + up, z + .5 + across} : new double[]{x + .5 + across, y + up, z + 1 + along};
    }

    /** The blocks the tear hangs in. */
    public List<Pos> opening() {
        List<Pos> out = new ArrayList<>();
        for (int along = 0; along <= 1; along++) {
            for (int up = 1; up <= 3; up++) out.add(at(along, up, 0));
        }
        return out;
    }

    /** Air around the tear, so it can be walked into from either side. */
    public List<Pos> clearance() {
        List<Pos> out = new ArrayList<>();
        for (int across = -2; across <= 2; across++) {
            for (int along = -1; along <= 2; along++) {
                for (int up = 1; up <= 4; up++) out.add(at(along, up, across));
            }
        }
        return out;
    }

    /** The ground under the clearance. */
    public List<Pos> floor() {
        List<Pos> out = new ArrayList<>();
        for (int across = -2; across <= 2; across++) {
            for (int along = -1; along <= 2; along++) out.add(at(along, 0, across));
        }
        return out;
    }

    /** Every block the rift may write. */
    public List<Pos> all() {
        List<Pos> out = new ArrayList<>(floor());
        out.addAll(clearance());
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

    /** Where a traveller arrives: in front of the tear, two blocks out, facing away from it. */
    public double[] landing() {
        if (alongX) return new double[]{x + 1.0, y + 1, z + 2.5, 0f};
        return new double[]{x + 2.5, y + 1, z + 1.0, -90f};
    }

    /** The middle of the tear, for messages and the map. */
    public Pos centre() {
        return at(1, 2, 0);
    }

    /** Whether someone whose feet are at this point stands in the tear. */
    public boolean touches(double px, double py, double pz) {
        double along = alongX ? px - x - 1 : pz - z - 1;
        double across = alongX ? pz - z - .5 : px - x - .5;
        double up = py - y;
        return Math.abs(along) <= 2.6 && Math.abs(across) <= .8 && up >= .5 && up <= 5;
    }
}
