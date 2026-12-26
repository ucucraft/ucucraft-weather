package net.ucucraft.weather.fx;

import java.lang.reflect.Method;
import java.util.List;
import java.util.logging.Logger;
import java.util.stream.IntStream;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;

/**
 * Tells a player's client that entities ride on the player's own head, without the server knowing.
 * The client then draws them exactly where the player is on every frame, while an entity that is
 * teleported after the player always trails a few ticks behind. Real passengers won't do: the
 * server refuses to move a player who carries any to another world.
 *
 * <p>The Paper API has no such packet, so it goes through the server's classes by reflection; when
 * they change, {@link #mount} returns false and the caller teleports the entities instead.
 */
public final class Riders {
    private final Logger log;
    private Method handle, writeInt, writeArray, decode, send;
    private java.lang.reflect.Constructor<?> buffer;
    private java.lang.reflect.Field connection;
    private Object codec;
    private Method unpooled;
    private boolean broken;

    public Riders(Logger log) {
        this.log = log;
    }

    private void find(Player p) throws ReflectiveOperationException {
        ClassLoader loader = p.getClass().getClassLoader();
        Class<?> buf = Class.forName("net.minecraft.network.FriendlyByteBuf", true, loader);
        Class<?> packet = Class.forName("net.minecraft.network.protocol.game.ClientboundSetPassengersPacket", true, loader);
        Class<?> bytes = Class.forName("io.netty.buffer.ByteBuf", true, loader);
        unpooled = Class.forName("io.netty.buffer.Unpooled", true, loader).getMethod("buffer");
        buffer = buf.getConstructor(bytes);
        writeInt = buf.getMethod("writeVarInt", int.class);
        writeArray = buf.getMethod("writeVarIntArray", int[].class);
        codec = packet.getField("STREAM_CODEC").get(null);
        decode = Class.forName("net.minecraft.network.codec.StreamDecoder", true, loader).getMethod("decode", Object.class);
        handle = p.getClass().getMethod("getHandle");
        connection = handle.getReturnType().getField("connection");
        send = connection.getType().getMethod("send", Class.forName("net.minecraft.network.protocol.Packet", true, loader));
    }

    public boolean works() {
        return !broken;
    }

    /** Shows these entities riding on the player, next to any real passengers. */
    public boolean mount(Player p, List<? extends Entity> riders) {
        if (broken) return false;
        try {
            if (send == null) find(p);
            Object out = buffer.newInstance(unpooled.invoke(null));
            writeInt.invoke(out, p.getEntityId());
            writeArray.invoke(out, (Object) IntStream.concat(p.getPassengers().stream().mapToInt(Entity::getEntityId),
                riders.stream().mapToInt(Entity::getEntityId)).toArray());
            send.invoke(connection.get(handle.invoke(p)), decode.invoke(codec, out));
            return true;
        } catch (ReflectiveOperationException | RuntimeException e) {
            broken = true;
            log.warning("Can't attach the eclipse to players, so it will trail behind them as they move: " + e);
            return false;
        }
    }
}
