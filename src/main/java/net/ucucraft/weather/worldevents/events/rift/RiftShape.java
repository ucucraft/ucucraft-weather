package net.ucucraft.weather.worldevents.events.rift;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.random.RandomGenerator;

import org.bukkit.Material;

/**
 * The crystal gate around one end of the rift: a tall pointed crack in the air rimmed with crying
 * obsidian and amethyst, leaning crystal spikes around its foot and crystal spreading over the
 * ground. Pure geometry; {@link RiftService} places it and puts the old blocks back.
 *
 * @param blocks every block of it; {@link Material#LIGHT} and air inside the crack
 */
record RiftShape(Size size, Map<RiftFrame.Pos, Material> blocks) {

    /** Height of the crack above the floor, half its width, and the radius of the crystals around it. */
    enum Size {
        GIANT(38, 6.3, 14), SMALL(13, 3.2, 7);

        final int height;
        final double half;
        final int radius;

        Size(int height, double half, int radius) {
            this.height = height;
            this.half = half;
            this.radius = radius;
        }

        /** How far the lower tip is under the floor, so that the crack is wide enough to walk into. */
        int sunk() {
            return height / 9;
        }
    }

    /** Finds the ground at a column: the height of its top block, or {@link #NO_GROUND}. */
    interface Ground {
        int at(int x, int z);
    }

    static final int NO_GROUND = Integer.MIN_VALUE;

    /** Foot along and across the crack, lean along and across, height, radius; for the giant size. */
    private static final double[][] SPIKES = {
        {-10, 1, -.35, .05, 13, 2.6}, {10, -1, .3, 0, 17, 2.8}, {-14, 4, -.45, .2, 8, 2}, {14, 4, .5, .2, 9, 2.1},
        {-7, 6, -.2, .35, 7, 1.7}, {8, 7, .25, .4, 6, 1.6}, {-8, -6, -.2, -.3, 14, 2.2}, {9, -7, .2, -.3, 11, 2}};

    /** Half the width of the crack at a height 0..1 as a share of its widest: pointed at both ends. */
    static double tear(double height) {
        if (height <= 0 || height >= 1) return 0;
        return Math.pow(Math.sin(Math.PI * Math.pow(height, 0.85)), 0.8);
    }

    /** The jagged half-width of the crack {@code up} blocks above the floor. */
    static double width(Size size, double up) {
        return size.half * tear((up + size.sunk()) / (size.height + size.sunk())) * (1 + 0.16 * noise(up * 0.55));
    }

    /** How far the middle of the crack bends aside {@code up} blocks above the floor. */
    static double bend(Size size, double up) {
        return size.half * 0.19 * noise(up * 0.3);
    }

    private static double noise(double a) {
        return Math.sin(a * 1.7) * .5 + Math.sin(a * 3.1 + 1) * .3 + Math.sin(a * 5.3 + 2) * .2;
    }

    static RiftShape of(RiftFrame frame, Size size, Ground ground, RandomGenerator random) {
        Map<RiftFrame.Pos, Material> out = new LinkedHashMap<>();
        if (size == Size.SMALL) room(out, frame, size);
        crystalGround(out, frame, size, ground, random);
        double scale = size.height / (double) Size.GIANT.height;
        for (double[] s : SPIKES) spike(out, frame, ground, random, s, scale);
        crack(out, frame, size, random);
        // The way in stays clear and level whatever grew there.
        for (RiftFrame.Pos p : frame.clearance()) if (solid(out.get(p))) out.put(p, Material.AIR);
        for (RiftFrame.Pos p : frame.opening()) out.put(p, Material.LIGHT);
        for (RiftFrame.Pos p : frame.floor()) if (!solid(out.get(p))) out.remove(p);
        return new RiftShape(size, out);
    }

    private static boolean solid(Material m) {
        return m != null && m != Material.AIR && m != Material.LIGHT;
    }

    /** Room to see the small gate, which mostly stands in the thick of the Nether. */
    private static void room(Map<RiftFrame.Pos, Material> out, RiftFrame frame, Size size) {
        for (int up = 1; up <= size.height; up++) {
            for (int along = -5; along <= 5; along++) {
                for (int across = -6; across <= 6; across++) {
                    double high = (up - 1) / (double) size.height;
                    if (along * along / 30.0 + across * across / 42.0 + high * high <= 1) out.put(frame.at(along, up, across), Material.AIR);
                }
            }
        }
    }

    private static void crack(Map<RiftFrame.Pos, Material> out, RiftFrame frame, Size size, RandomGenerator random) {
        int reach = (int) Math.ceil(size.half) + 5;
        for (int up = -size.sunk(); up <= size.height; up++) {
            double width = width(size, up), bend = bend(size, up);
            double rim = 2.4 + 0.9 * noise(up * 0.8);
            for (int along = -reach; along <= reach; along++) {
                double beyond = Math.abs(along - 0.5 - bend) - width;
                if (beyond < 0) {
                    if (up >= 1) out.put(frame.at(along, up, 0), up % 2 == 0 ? Material.LIGHT : Material.AIR);
                    continue;
                }
                if (beyond >= rim) continue;
                int thick = beyond < 1 ? 2 : 1;
                for (int across = -thick; across <= thick; across++) {
                    out.put(frame.at(along, up, across), beyond < 1 ? pick(random, Material.CRYING_OBSIDIAN, .55, Material.AMETHYST_BLOCK)
                            : pick(random, Material.OBSIDIAN, .8, Material.CRYING_OBSIDIAN));
                }
            }
        }
    }

    private static void spike(Map<RiftFrame.Pos, Material> out, RiftFrame frame, Ground ground, RandomGenerator random,
                              double[] s, double scale) {
        double height = Math.max(3, s[4] * scale), radius = Math.max(.8, s[5] * Math.sqrt(scale));
        double foot = s[0] * Math.max(scale, .5), out0 = s[1] * Math.max(scale, .5);
        RiftFrame.Pos base = frame.at((int) Math.round(foot), 0, (int) Math.round(out0));
        int y = ground.at(base.x(), base.z());
        if (y == NO_GROUND || Math.abs(y - frame.y()) > 8) return;
        int lift = y - frame.y();
        for (double t = -2 / height; t <= 1; t += .5 / height) {
            double r = radius * (1 - Math.max(0, t));
            int k = (int) Math.ceil(r);
            for (int a = -k; a <= k; a++) {
                for (int b = -k; b <= k; b++) {
                    if (Math.hypot(a, b) > r + .2) continue;
                    RiftFrame.Pos p = frame.at((int) Math.round(foot + s[2] * t * height + a), (int) Math.round(t * height) + lift,
                            (int) Math.round(out0 + s[3] * t * height + b));
                    double roll = random.nextDouble();
                    out.put(p, roll < .45 ? Material.AMETHYST_BLOCK : roll < .75 ? Material.OBSIDIAN : Material.PURPLE_STAINED_GLASS);
                }
            }
        }
    }

    /** Crystal and stone in the top layer of the ground, thinning out with distance, with a few clusters on it. */
    private static void crystalGround(Map<RiftFrame.Pos, Material> out, RiftFrame frame, Size size, Ground ground, RandomGenerator random) {
        int r = size.radius;
        for (int along = -r; along <= r; along++) {
            for (int across = -r; across <= r; across++) {
                double d = Math.hypot(along, across) / r + .18 * noise(Math.atan2(across, along) * 3);
                if (d > 1 || random.nextDouble() > (d < .55 ? 1 : 1.25 - d * 1.25)) continue;
                RiftFrame.Pos column = frame.at(along, 0, across);
                int y = ground.at(column.x(), column.z());
                if (y == NO_GROUND || Math.abs(y - frame.y()) > 8) continue;
                double roll = random.nextDouble();
                Material m = roll < .35 ? Material.OBSIDIAN : roll < .55 ? Material.AMETHYST_BLOCK
                        : roll < .85 ? Material.SMOOTH_BASALT : Material.CALCITE;
                out.put(new RiftFrame.Pos(column.x(), y, column.z()), m);
                // Grass and flowers can't stay on crystal.
                boolean cluster = m == Material.AMETHYST_BLOCK && random.nextDouble() < .3;
                out.put(new RiftFrame.Pos(column.x(), y + 1, column.z()), cluster ? Material.AMETHYST_CLUSTER : Material.AIR);
                out.put(new RiftFrame.Pos(column.x(), y + 2, column.z()), Material.AIR);
            }
        }
    }

    private static Material pick(RandomGenerator random, Material a, double chance, Material b) {
        return random.nextDouble() < chance ? a : b;
    }
}
