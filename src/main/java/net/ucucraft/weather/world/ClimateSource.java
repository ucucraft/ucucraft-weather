package net.ucucraft.weather.world;

import java.util.logging.Logger;
import net.ucucraft.weather.model.Atmosphere;
import net.ucucraft.weather.model.Belt;
import net.ucucraft.weather.model.Vec;
import org.bukkit.Bukkit;
import org.bukkit.World;

/**
 * Region, belt and coastline at a column. Uses the Natural Resources map when that plugin is
 * installed; otherwise the vanilla biome temperature picks the belt near players and a
 * configured belt stands in everywhere else.
 */
public final class ClimateSource {
    /** @param mapped true when the answer came from the Sundered Sea map */
    public record Local(Belt belt, String region, boolean openSea, int surfaceY, boolean mapped) {}

    /** Implemented by the Natural Resources adapter. */
    public interface Lookup {
        Local column(World world, int x, int z);
    }

    private final Lookup map;
    private Belt fallback;

    private ClimateSource(Lookup map, Belt fallback) {
        this.map = map;
        this.fallback = fallback;
    }

    public static ClimateSource create(Logger log, Belt fallback) {
        Lookup map = null;
        if (Bukkit.getPluginManager().isPluginEnabled("UcucraftNaturalResources")) {
            try {
                map = net.ucucraft.weather.integration.NaturalResourcesLookup.create();
            } catch (LinkageError | RuntimeException e) {
                log.warning("Natural Resources is installed but its climate map could not be used: " + e);
            }
        }
        log.info(map != null ? "Regions and climate belts come from Natural Resources."
            : "Natural Resources not found: belts follow vanilla biome temperature.");
        return new ClimateSource(map, fallback);
    }

    public net.ucucraft.weather.model.Landmasses landmasses(World world, Atmosphere.Bounds bounds) {
        if (map == null) return null;
        int sea = world.getSeaLevel();
        return new net.ucucraft.weather.model.Landmasses(bounds, (x, z) -> {
            Local sample = map.column(world, x, z);
            return sample != null && !sample.openSea() && sample.surfaceY() >= sea;
        });
    }

    public boolean hasMap() {
        return map != null;
    }

    public void fallback(Belt belt) {
        this.fallback = belt;
    }

    /**
     * The column at a position. Without the map, the belt comes from the biome temperature at
     * the given height (callers pass positions in loaded chunks only).
     */
    public Local at(World world, int x, int y, int z) {
        if (map != null) {
            Local local = map.column(world, x, z);
            if (local != null) return local;
        }
        if (!world.isChunkLoaded(x >> 4, z >> 4)) return new Local(fallback, null, false, Integer.MIN_VALUE, false);
        Belt belt = Belt.fromBiomeTemperature(world.getTemperature(x, y, z));
        return new Local(belt, null, false, Integer.MIN_VALUE, false);
    }

    /** For the atmosphere: map answers anywhere, fallback belt elsewhere; never loads chunks. */
    public Atmosphere.Probe probe(World world) {
        return new Atmosphere.Probe() {
            // Belt and region are asked one after the other for the same point; read the map once.
            // One immutable holder, so a reader on another thread never pairs a point with another's column.
            private record Memo(int x, int z, Local local) {
            }

            private volatile Memo last = new Memo(Integer.MIN_VALUE, Integer.MIN_VALUE, null);

            private Local column(double x, double z) {
                if (map == null) return null;
                int ix = (int) Math.floor(x), iz = (int) Math.floor(z);
                Memo memo = last;
                if (memo.x() != ix || memo.z() != iz) {
                    memo = new Memo(ix, iz, map.column(world, ix, iz));
                    last = memo;
                }
                return memo.local();
            }

            @Override
            public Belt belt(double x, double z) {
                Local l = column(x, z);
                return l != null ? l.belt() : fallback;
            }

            @Override
            public String region(double x, double z) {
                Local l = column(x, z);
                return l != null ? l.region() : null;
            }

            @Override
            public boolean openSea(double x, double z) {
                Local l = column(x, z);
                return l != null && l.openSea();
            }
        };
    }

    /**
     * Whether a column lies on a coast: land within distance of open sea, or sea within
     * distance of land. Null when the map does not cover it.
     */
    public Boolean shore(World world, int x, int z, int distance) {
        if (map == null) return null;
        Local centre = map.column(world, x, z);
        if (centre == null) return null;
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4;
            Local ring = map.column(world, x + (int) Math.round(Math.cos(a) * distance), z + (int) Math.round(Math.sin(a) * distance));
            if (ring != null && ring.openSea() != centre.openSea()) return true;
        }
        return false;
    }

    /** Approximate distance to the nearest mapped coastline, or null without map coverage. */
    public Double coastDistance(World world, int x, int z, int maxDistance) {
        if (map == null) return null;
        Local centre = map.column(world, x, z);
        if (centre == null) return null;
        for (int r = 16; r <= maxDistance; r += 16) {
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                Local sample = map.column(world, x + (int)Math.round(Math.cos(a) * r), z + (int)Math.round(Math.sin(a) * r));
                if (sample != null && sample.openSea() != centre.openSea()) return (double)r;
            }
        }
        return (double)maxDistance;
    }

    /** Unit vector from a column toward the nearest open sea within distance, or null. */
    public Vec seaward(World world, int x, int z, int distance) {
        if (map == null) return null;
        Vec sum = Vec.ZERO;
        for (int r = distance / 3; r <= distance; r += Math.max(4, distance / 3))
            for (int i = 0; i < 16; i++) {
                double a = i * Math.PI / 8;
                Vec d = new Vec(Math.cos(a), Math.sin(a));
                Local l = map.column(world, x + (int) Math.round(d.x() * r), z + (int) Math.round(d.z() * r));
                if (l != null && l.openSea()) sum = sum.plus(d);
            }
        double len = sum.length();
        return len < 1e-6 ? null : sum.times(1 / len);
    }
}
