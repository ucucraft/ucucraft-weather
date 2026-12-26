package net.ucucraft.weather.worldevents.events.rift;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

import com.destroystokyo.paper.ParticleBuilder;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Player;

/**
 * Fills the crack of a rift with particles instead of portal blocks: a thick violet haze, bright arms
 * of light turning slowly around its heart, portal sparks sucked in from outside and dragon's breath
 * seeping from the rim. In the last minute it all turns red.
 */
final class RiftLight {

    /** Ticks between two calls of {@link #draw}. */
    static final int STEP = 2;
    /** Blocks from which everything is drawn, and the haze and the arms only. */
    private static final double NEAR = 48, FAR = 192;

    private final World world;
    private final RiftFrame frame;
    private final RiftShape.Size size;
    private final RandomGenerator random;

    RiftLight(World world, RiftFrame frame, RiftShape.Size size, RandomGenerator random) {
        this.world = world;
        this.frame = frame;
        this.size = size;
        this.random = random;
    }

    void draw(long age, boolean closing) {
        RiftFrame.Pos c = frame.centre();
        if (!world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) return;
        Location at = new Location(world, c.x() + .5, c.y() + .5, c.z() + .5);
        List<Player> near = new ArrayList<>(), far = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            double distance = player.getLocation().distanceSquared(at);
            if (distance <= NEAR * NEAR) near.add(player);
            if (distance <= FAR * FAR) far.add(player);
        }
        if (far.isEmpty()) return;
        double share = size.height / (double) RiftShape.Size.GIANT.height;
        haze(far, closing, (int) Math.ceil(14 * share));
        arms(far, closing, age / 20.0, (int) Math.ceil(24 * share));
        if (near.isEmpty()) return;
        pull(near, (int) Math.ceil(6 * share));
        breath(near, closing, (int) Math.ceil(4 * share));
    }

    /**
     * Large motes, thick enough to hide what is behind the crack. They live for seconds, so a few
     * packets of five every other tick keep it full; the rim hides the ones that stray.
     */
    private void haze(List<Player> viewers, boolean closing, int count) {
        for (int i = 0; i < count; i++) {
            double[] p = inside(0.85);
            int[] colours = closing ? new int[]{0x4A0818, 0x7E1030, 0xB01C3C} : new int[]{0x2B0A6B, 0x4B18A8, 0x6A25D9};
            double wide = size.half * 0.12;
            builder(Particle.DUST, viewers, p).count(5).offset(frame.alongX() ? wide : .1, .9, frame.alongX() ? .1 : wide)
                    .data(new Particle.DustOptions(Color.fromRGB(colours[random.nextInt(colours.length)]), 4)).spawn();
        }
    }

    /** Three arms of light winding into the heart of the crack, in front of the haze on both sides. */
    private void arms(List<Player> viewers, boolean closing, double seconds, int count) {
        double middle = size.height * 0.45;
        for (int i = 0; i < count; i++) {
            double r = Math.pow(random.nextDouble(), 0.6);
            double angle = (i % 3) * 2 * Math.PI / 3 + 4.5 * r - 0.5 * seconds + (random.nextDouble() - .5) * .3;
            double up = middle + Math.sin(angle) * r * size.height * 0.5;
            if (up < 1) continue;
            double along = RiftShape.bend(size, up) + Math.cos(angle) * r * RiftShape.width(size, up);
            int colour = closing ? (r < .3 ? 0xFFE2C8 : r < .65 ? 0xFF8A70 : 0xFF4A5E) : r < .3 ? 0xFFE9FF : r < .65 ? 0xE58CFF : 0xB85CFF;
            dust(viewers, frame.point(along, up, i % 2 == 0 ? .7 : -.7), colour, (float) (2.6 - r));
        }
    }

    /** Vanilla portal sparks: they appear around the crack and fly into it. */
    private void pull(List<Player> viewers, int count) {
        for (int i = 0; i < count; i++) {
            double[] p = inside(0.7);
            builder(Particle.PORTAL, viewers, p).count(10).offset(.8, .8, .8).extra(1.6).spawn();
        }
    }

    /** Violet breath and glints along the rim. */
    private void breath(List<Player> viewers, boolean closing, int count) {
        for (int i = 0; i < count; i++) {
            double up = 1 + random.nextDouble() * (size.height - 2);
            double along = RiftShape.bend(size, up) + (random.nextBoolean() ? 1 : -1) * RiftShape.width(size, up);
            double[] p = frame.point(along, up, (random.nextDouble() - .5) * 1.5);
            builder(closing ? Particle.FLAME : Particle.WITCH, viewers, p).count(2).offset(.2, .4, .3).extra(.01).spawn();
            if (i % 2 == 0) builder(Particle.REVERSE_PORTAL, viewers, p).count(4).offset(.2, .5, .3).extra(.04).spawn();
        }
    }

    /** A random point in the crack, within a share of its width. */
    private double[] inside(double share) {
        double up, width;
        do {
            up = 1 + random.nextDouble() * (size.height - 1);
            width = RiftShape.width(size, up);
        } while (random.nextDouble() * size.half * 1.2 > width);
        double along = RiftShape.bend(size, up) + (random.nextDouble() * 2 - 1) * width * share;
        return frame.point(along, up, (random.nextDouble() - .5) * .3);
    }

    private void dust(List<Player> viewers, double[] p, int colour, float scale) {
        builder(Particle.DUST, viewers, p).count(1).offset(0, 0, 0).data(new Particle.DustOptions(Color.fromRGB(colour), scale)).spawn();
    }

    private ParticleBuilder builder(Particle particle, List<Player> viewers, double[] p) {
        return new ParticleBuilder(particle).location(world, p[0], p[1], p[2]).receivers(viewers).source(null).force(true);
    }
}
