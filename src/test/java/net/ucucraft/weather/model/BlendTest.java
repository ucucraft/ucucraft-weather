package net.ucucraft.weather.model;

import static org.junit.jupiter.api.Assertions.*;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlendTest {
    static double shareOfEast(double x, double radius) {
        return Blend.shares(x, 0, radius, (px, pz) -> px < 0 ? "west" : "east").getOrDefault("east", 0.0);
    }

    @Test void neighbourShareRisesSteadilyAcrossTheBorder() {
        assertEquals(Map.of("west", 1.0), Blend.shares(-200, 0, 96, (px, pz) -> px < 0 ? "west" : "east"));
        assertEquals(0, shareOfEast(-97, 96));
        assertEquals(1, shareOfEast(97, 96));
        assertEquals(0.5, shareOfEast(-0.01, 96), 0.1);
        double last = 0;
        for (double x = -96; x <= 96; x += 4) {
            double share = shareOfEast(x, 96);
            assertTrue(share >= last, "monotonic at " + x);
            assertTrue(share - last <= 0.2, "no big jump at " + x);
            last = share;
        }
    }

    @Test void radiusZeroKeepsHardEdgesAndUnknownPointsAreSkipped() {
        assertEquals(1, shareOfEast(0.5, 0));
        assertEquals(0, shareOfEast(-0.5, 0));
        var shares = Blend.shares(0, 0, 50, (px, pz) -> px > 10 ? null : "here");
        assertEquals(Map.of("here", 1.0), shares);
        assertTrue(Blend.shares(0, 0, 50, (px, pz) -> null).isEmpty());
    }

    @Test void beltWindFadesAcrossTheBeltLine() {
        // ModelTest's probe: boreal wind from 270 north of z = 0, tropical from 80 south of it.
        Atmosphere hard = ModelTest.atmosphere(), soft = ModelTest.atmosphere();
        soft.blend(96);
        double hardJump = hard.sample(0, -1, 0).wind().plus(hard.sample(0, 1, 0).wind().times(-1)).length();
        double softJump = soft.sample(0, -1, 0).wind().plus(soft.sample(0, 1, 0).wind().times(-1)).length();
        assertTrue(hardJump > 0.5, "belts differ: " + hardJump);
        assertTrue(softJump < hardJump / 4, "blended: " + softJump);
        assertEquals(hard.sample(0, -500, 0).wind(), soft.sample(0, -500, 0).wind(), "unchanged far from the line");
    }

    @Test void showerThinsOutAcrossADryRegionBorder() {
        // Region "dry" (wetness 0.25) starts at x < −3000.
        Atmosphere a = ModelTest.atmosphere();
        a.blend(96);
        var s = a.add(ModelTest.shower(), -3000, -1000, new java.util.SplittableRandom(1));
        s.age = s.lifeSeconds / 2;
        double wet = a.sample(-2940, -1000, 0).precipitation(), dry = a.sample(-3060, -1000, 0).precipitation();
        double edge = a.sample(-3000, -1000, 0).precipitation();
        assertTrue(edge < wet && edge > dry, wet + " > " + edge + " > " + dry);
    }

    @Test void mixedOutlooksScaleTheirFloors() {
        var half = new EnumMap<DailyWeather, Double>(DailyWeather.class);
        half.put(DailyWeather.RAINY, 0.5);
        half.put(DailyWeather.MISTY, 0.25);
        half.put(DailyWeather.FROSTY, 0.25);
        var mix = DailyWeather.Mix.of(DailyWeather.RAINY, half);
        var sample = mix.apply(Atmosphere.Sample.CLEAR, false);
        assertEquals(0.23, sample.precipitation(), 1e-9);
        assertEquals(0.1325, sample.fog(), 1e-9);
        assertEquals(-1.25, mix.degrees(), 1e-9);
        assertEquals(DailyWeather.RAINY, mix.main());
        for (var outlook : List.of(DailyWeather.values()))
            assertEquals(outlook.apply(Atmosphere.Sample.CLEAR, false), DailyWeather.Mix.of(outlook, Map.of(outlook, 1.0)).apply(Atmosphere.Sample.CLEAR, false));
    }
}
