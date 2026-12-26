package net.ucucraft.weather.worldevents.events.rift;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

import com.destroystokyo.paper.ParticleBuilder;
import net.ucucraft.weather.fx.Displays;
import net.ucucraft.weather.fx.Fx;
import net.ucucraft.weather.fx.PackBuilder;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.joml.Vector3f;

/**
 * Draws a rift: a giant purple tear standing in the ground, with curtains of light like an aurora's
 * swaying on both sides and sparks rising from its foot. Players without the weather pack see the
 * tear as translucent purple strips. It opens from a slit and narrows again in its last minute.
 */
final class RiftLight {

    /** Ticks between two calls of {@link #draw}. */
    static final int STEP = 2;
    /** Ticks between two moves of the displays, which glide in between. */
    private static final int GLIDE = 10;
    /** Blocks from which the sparks are drawn, and the displays are shown. */
    private static final double NEAR = 56, FAR = 400;
    private static final double OPENING = 60;
    private static final int STRIPS = 14;

    private final World world;
    private final RiftFrame frame;
    private final double height;
    private final RandomGenerator random;
    private final Fx fx;
    /** The pack's tear and curtains, and the strips for players without the pack. */
    private final List<Display> models = new ArrayList<>(), strips = new ArrayList<>();
    private double open;

    /** @param fx the display layer, or null to draw sparks only */
    RiftLight(World world, RiftFrame frame, double height, RandomGenerator random, Fx fx) {
        this.world = world;
        this.frame = frame;
        this.height = height;
        this.random = random;
        this.fx = fx;
    }

    /** How far a curtain sways out of its line at {@code u}, −1..1, slowly folding along it. */
    static double fold(double u, double seconds, double phase) {
        return 0.6 * Math.sin(3.1 * u + 0.8 * seconds + phase) + 0.4 * Math.sin(7.3 * u - 1.3 * seconds + 2 * phase);
    }

    /** How wide the tear stands open, 0..1, {@code age} ticks after it opened. */
    static double opening(long age, boolean closing) {
        double k = Math.clamp(age / OPENING, 0, 1);
        return k * k * (3 - 2 * k) * (closing ? 0.5 : 1);
    }

    void draw(long age, boolean closing) {
        RiftFrame.Pos c = frame.centre();
        if (!world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) return;
        double[] foot = frame.point(0, 1, 0);
        Location at = new Location(world, foot[0], foot[1], foot[2]);
        List<Player> near = new ArrayList<>(), far = new ArrayList<>();
        for (Player player : world.getPlayers()) {
            double distance = player.getLocation().distanceSquared(at);
            if (distance <= NEAR * NEAR) near.add(player);
            if (distance <= FAR * FAR) far.add(player);
        }
        if (!near.isEmpty()) sparks(near, age / 20.0);
        if (fx == null || far.isEmpty() || age % GLIDE >= STEP) return;
        double target = opening(age + GLIDE, closing);
        // The last minute narrows it over a few seconds instead of at once.
        open = target < open ? Math.max(target, open - 0.05) : target;
        boolean fresh = spawn(at);
        shape(age / 20.0, fresh ? 0 : GLIDE);
        for (Player player : far) {
            boolean pack = fx.hasPack(player);
            for (Display d : models) show(d, player, pack);
            for (Display d : strips) show(d, player, !pack);
        }
    }

    void remove() {
        for (Display d : models) fx.displays().remove(d);
        for (Display d : strips) fx.displays().remove(d);
        models.clear();
        strips.clear();
    }

    private void show(Display d, Player player, boolean visible) {
        if (visible) fx.displays().show(d, player);
        else fx.displays().hide(d, player);
    }

    /** Puts the displays there; again after their chunk was unloaded, because they are never saved. */
    private boolean spawn(Location at) {
        if (!models.isEmpty() && models.stream().allMatch(Display::isValid) && strips.stream().allMatch(Display::isValid)) return false;
        remove();
        models.add(fx.displays().model(at, PackBuilder.RIFT));
        for (int i = 0; i < 2 * PackBuilder.RIFT_CURTAINS; i++) {
            models.add(fx.displays().model(at, PackBuilder.RIFT_CURTAIN + i % PackBuilder.RIFT_CURTAINS));
        }
        for (int i = 0; i < STRIPS; i++) {
            strips.add(fx.displays().veil(at, Color.fromRGB(i % 2 == 0 ? 0x9A35FF : 0xC65BFF)));
        }
        for (Display d : models) d.setViewRange(8f);
        for (Display d : strips) d.setViewRange(8f);
        // The tear is flat, so it turns to whoever looks at it instead of thinning to a line from the side.
        models.getFirst().setBillboard(Display.Billboard.VERTICAL);
        for (Display d : strips) d.setBillboard(Display.Billboard.VERTICAL);
        return true;
    }

    private void shape(double seconds, int ticks) {
        // The tear: its lower tip is under the ground, so it is wide enough to walk into at its foot.
        double width = height * 0.6, sunk = height * 0.11;
        double breath = 1 + 0.03 * Math.sin(seconds * 0.9);
        Displays.transform(models.getFirst(), new Vector3f(0, (float) (height / 2 - sunk), 0), 0, 0,
                new Vector3f((float) Math.max(0.001, width * open * breath / 3), (float) (height * (0.4 + 0.6 * open) / 3), 1), ticks);

        // Two curtains, before and behind it, bent around the tear.
        int panels = PackBuilder.RIFT_CURTAINS;
        double curtain = height * 0.85 * Math.max(0.02, open);
        for (int i = 0; i < 2 * panels; i++) {
            int side = i < panels ? 1 : -1;
            Vector3f a = curtain((i % panels) / (double) panels, side, seconds), b = curtain((i % panels + 1) / (double) panels, side, seconds);
            double dx = b.x - a.x, dz = b.z - a.z;
            Vector3f middle = a.lerp(b, 0.5f);
            middle.y = (float) (curtain / 2 - height * 0.12);
            Displays.transform(models.get(1 + i), middle, (float) -Math.atan2(dz, dx), 0,
                    new Vector3f((float) (Math.hypot(dx, dz) * 1.003 / 3), (float) (curtain / 3), 1), ticks);
        }

        // Without the pack: upright strips that together have the shape of the tear.
        double half = width / 2 * PackBuilder.TEAR * open, step = 2 * half / STRIPS;
        for (int i = 0; i < STRIPS; i++) {
            double u = (i + 0.5) / STRIPS * 2 - 1;
            double tall = height * (0.25 + 0.75 * Math.sqrt(1 - u * u)) * (0.92 + 0.08 * fold(4 * u, seconds, 1));
            Vector3f at = new Vector3f((float) (u * half), (float) ((height - tall) / 2 - sunk), 0.01f * i);
            Displays.transform(strips.get(i), at, 0, 0,
                    new Vector3f((float) Math.max(0.001, step * 2.4), (float) (tall * 4), 1), ticks);
        }
    }

    private Vector3f curtain(double u, int side, double seconds) {
        double s = 2 * u - 1, sway = fold(s, seconds * 0.5, side);
        return offset(s * height * 0.42, side * height * (0.17 - 0.13 * s * s) + side * height * 0.03 * sway);
    }

    /** A point relative to the foot of the tear. */
    private Vector3f offset(double along, double across) {
        return frame.alongX() ? new Vector3f((float) along, 0, (float) across) : new Vector3f((float) across, 0, (float) along);
    }

    /** Purple sparks climbing out of the foot. */
    private void sparks(List<Player> viewers, double seconds) {
        for (int i = 0; i < 8; i++) {
            double u = random.nextDouble() * 2 - 1, along = u * 2.6 * open, across = (random.nextDouble() - 0.5) * 1.6;
            double up = 1 + random.nextDouble() * 4, sway = 0.8 * fold(u, seconds, 3);
            double[] from = frame.point(along, up, across), to = frame.point(along * 1.3 + sway, up + 3 + random.nextDouble() * 3, across * 1.5);
            new ParticleBuilder(Particle.TRAIL).count(1).offset(0, 0, 0).force(true).source(null)
                    .data(new Particle.Trail(new Location(world, to[0], to[1], to[2]), Color.fromRGB(i % 2 == 0 ? 0xC65BFF : 0x8E2BFF), 26))
                    .location(world, from[0], from[1], from[2]).receivers(viewers).spawn();
        }
    }
}
