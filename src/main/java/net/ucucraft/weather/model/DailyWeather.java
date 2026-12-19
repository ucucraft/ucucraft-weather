package net.ucucraft.weather.model;

import java.util.Map;
import java.util.SplittableRandom;

/** One reproducible outlook per authored region and calendar day, independent of visit order. */
public enum DailyWeather {
    FAIR, RAINY, SLIPPERY, WINDY, MISTY, HOT, FROSTY;

    public static String region(String name, int x, int z) {
        return name != null ? name : "sector_" + Math.floorDiv(x, 768) + "_" + Math.floorDiv(z, 768);
    }

    public static DailyWeather forecast(long seed, long day, String region, String season, double wetness) {
        var random = new SplittableRandom(seed ^ day * 0x9e3779b97f4a7c15L ^ region.hashCode());
        double roll = random.nextDouble();
        if (roll < 0.19) return switch (season) {
            case "winter" -> FROSTY;
            case "summer" -> HOT;
            case "spring" -> wetness >= 0.5 ? RAINY : FAIR;
            case "autumn" -> WINDY;
            default -> FAIR;
        };
        if (roll < 0.32) return WINDY;
        if (roll < 0.42) return MISTY;
        if (roll < 0.51 && wetness >= 0.5) return SLIPPERY;
        if (roll < 0.51 + 0.19 * Math.clamp(wetness, 0, 1.8)) return RAINY;
        return FAIR;
    }

    public double degrees() {
        return this == HOT ? 4 : this == FROSTY ? -5 : 0;
    }

    public Atmosphere.Sample apply(Atmosphere.Sample base, boolean fixedWind) {
        return Mix.of(this).apply(base, fixedWind);
    }

    /**
     * The outlooks around a point, blended across area borders: the share of rainy, misty and
     * windy days, and the mean temperature shift. {@code main} is the outlook of the area the
     * point is in, for conditions and display.
     */
    public record Mix(DailyWeather main, double rainy, double misty, double windy, double degrees) {
        /** Floors a full rainy, misty or windy day sets under precipitation, fog and wind. */
        static final double RAIN = 0.46, FOG = 0.53, WIND = 0.85;

        public static Mix of(DailyWeather only) {
            return new Mix(only, only == RAINY ? 1 : 0, only == MISTY ? 1 : 0, only == WINDY ? 1 : 0, only.degrees());
        }

        /** @param shares outlook → share, summing to 1 */
        public static Mix of(DailyWeather main, Map<DailyWeather, Double> shares) {
            double rainy = 0, misty = 0, windy = 0, degrees = 0;
            for (var e : shares.entrySet()) {
                double share = e.getValue();
                if (e.getKey() == RAINY) rainy += share;
                if (e.getKey() == MISTY) misty += share;
                if (e.getKey() == WINDY) windy += share;
                degrees += share * e.getKey().degrees();
            }
            return new Mix(main, rainy, misty, windy, degrees);
        }

        public Atmosphere.Sample apply(Atmosphere.Sample base, boolean fixedWind) {
            double rain = Math.max(RAIN * rainy, base.precipitation());
            double fog = Math.max(FOG * misty, base.fog());
            Vec wind = base.wind();
            double floor = WIND * windy;
            if (!fixedWind && floor > 0 && wind.length() < floor)
                wind = wind.length() < 0.001 ? new Vec(floor, 0) : wind.times(floor / wind.length());
            return new Atmosphere.Sample(rain, base.storm(), fog, Math.max(rain, base.cloud()), wind);
        }
    }
}
