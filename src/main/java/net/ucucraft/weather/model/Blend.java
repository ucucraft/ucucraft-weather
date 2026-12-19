package net.ucucraft.weather.model;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

/**
 * Softens borders between areas (regions, sectors, biomes): the share of each area among
 * points around a centre. Deep inside an area its share is 1; walking towards a border the
 * neighbour's share rises gradually, reaching about one half on the line, so whatever is keyed
 * by area fades in over a band about twice the radius wide instead of switching at the line.
 */
public final class Blend {
    private Blend() {}

    /** Unit offsets: an outer ring of 8 and an inner ring of 8 at half the radius, turned 22.5°. */
    private static final double[] OUTER_X = new double[8], OUTER_Z = new double[8], INNER_X = new double[8], INNER_Z = new double[8];

    static {
        for (int i = 0; i < 8; i++) {
            double a = i * Math.PI / 4, b = a + Math.PI / 8;
            OUTER_X[i] = Math.cos(a);
            OUTER_Z[i] = Math.sin(a);
            INNER_X[i] = 0.5 * Math.cos(b);
            INNER_Z[i] = 0.5 * Math.sin(b);
        }
    }

    /**
     * Shares of each key around (x, z), summing to 1. {@code key} returns null for a point it
     * cannot answer (an unloaded chunk): that point is left out. With radius 0, or when the
     * centre and the outer ring agree, the centre's key alone, after nine lookups. Empty when no
     * point answered.
     */
    public static <K> Map<K, Double> shares(double x, double z, double radius, BiFunction<Double, Double, K> key) {
        K centre = key.apply(x, z);
        if (radius <= 0) return centre == null ? Map.of() : Map.of(centre, 1.0);
        Object[] outer = new Object[8];
        boolean uniform = centre != null;
        for (int i = 0; i < 8; i++) {
            outer[i] = key.apply(x + OUTER_X[i] * radius, z + OUTER_Z[i] * radius);
            if (outer[i] != null && !outer[i].equals(centre)) uniform = false;
        }
        if (uniform) return Map.of(centre, 1.0);
        Map<K, Double> counts = new HashMap<>();
        int n = 0;
        if (centre != null) {
            counts.merge(centre, 1.0, Double::sum);
            n++;
        }
        for (int i = 0; i < 8; i++) {
            @SuppressWarnings("unchecked") K k = (K) outer[i];
            if (k != null) {
                counts.merge(k, 1.0, Double::sum);
                n++;
            }
            K inner = key.apply(x + INNER_X[i] * radius, z + INNER_Z[i] * radius);
            if (inner != null) {
                counts.merge(inner, 1.0, Double::sum);
                n++;
            }
        }
        if (n == 0) return Map.of();
        double total = n;
        counts.replaceAll((k, v) -> v / total);
        return counts;
    }
}
