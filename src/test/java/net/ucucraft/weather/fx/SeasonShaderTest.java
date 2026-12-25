package net.ucucraft.weather.fx;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipInputStream;
import net.ucucraft.weather.model.Calendar;
import net.ucucraft.weather.model.Season;
import org.junit.jupiter.api.Test;

class SeasonShaderTest {
    static Season season(String key) {
        return new Season(key, key, 8, Map.of(), Map.of(), 1);
    }

    static final Calendar YEAR = new Calendar(List.of(season("spring"), season("summer"), season("autumn"), season("winter")));

    static Calendar.Date at(double day) {
        return YEAR.date((long) (day * Calendar.TICKS_PER_DAY), 0);
    }

    @Test void thePackCarriesTheShadersInAnOverlayForThisVersionOnly() throws Exception {
        var files = new HashMap<String, byte[]>();
        try (var in = new ZipInputStream(new ByteArrayInputStream(PackBuilder.zip()))) {
            for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) files.put(e.getName(), in.readAllBytes());
        }
        var meta = JsonParser.parseString(new String(files.get("pack.mcmeta"), StandardCharsets.UTF_8)).getAsJsonObject();
        var entry = meta.getAsJsonObject("overlays").getAsJsonArray("entries").get(0).getAsJsonObject();
        assertEquals(PackBuilder.SHADER_OVERLAY, entry.get("directory").getAsString());
        assertEquals(PackBuilder.RESOURCE_FORMAT, entry.get("min_format").getAsInt());
        assertEquals(PackBuilder.RESOURCE_FORMAT, entry.get("max_format").getAsInt());
        String dir = PackBuilder.SHADER_OVERLAY + "/assets/";
        String terrain = new String(files.get(dir + "minecraft/shaders/core/terrain.vsh"), StandardCharsets.UTF_8);
        assertTrue(terrain.contains("#include <ucucraft_weather:seasons.glsl>"));
        assertTrue(new String(files.get(dir + "minecraft/shaders/core/lightmap.fsh"), StandardCharsets.UTF_8).contains("seasonCode"));
        assertTrue(new String(files.get(dir + "ucucraft_weather/shaders/include/seasons.glsl"), StandardCharsets.UTF_8).contains("season_tint"));
        assertFalse(files.keySet().stream().anyMatch(f -> f.contains("colormap")), "no colour maps: the shader repaints");
        String sodium = new String(files.get(dir + "sodium/shaders/blocks/block_layer_opaque.fsh"), StandardCharsets.UTF_8);
        assertTrue(sodium.contains("season_tint_shaded") && sodium.contains("polyformproject.org"));
        assertTrue(new String(files.get(dir + "sodium/shaders/blocks/block_layer_opaque.vsh"), StandardCharsets.UTF_8).contains("season_code(u_LightTex)"));
        assertEquals("terrain.vsh", meta.getAsJsonObject("sodium").getAsJsonArray("ignored_shaders").get(0).getAsString());
    }

    /** Custom biome colours (an orange autumn forest, cherry groves) are far from the colour maps the
     *  season cubics were fitted on, and the cubics turned them magenta; the weight fades them out. */
    @Test void theSeasonRepaintFadesOutAwayFromTheColourMaps() throws Exception {
        String glsl;
        try (var in = SeasonShaderTest.class.getResourceAsStream("/shaders/include/seasons.glsl")) {
            glsl = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        assertTrue(glsl.contains("float season_map_distance(vec3 c)"));
        String weight = glsl.substring(glsl.indexOf("float season_weight(vec3 c)"), glsl.indexOf("vec3 season_tint(vec3 c, int code)"));
        assertTrue(weight.contains("season_map_distance(c)"), "season_weight fades with the distance from the maps");
        assertFalse(java.util.regex.Pattern.compile("\\b(float|vec2|vec3|bool|int)\\s+(out|in|inout|sample|filter|input|output)\\b").matcher(glsl).find(),
            "no GLSL keyword used as a variable name");
    }

    /** Sodium Extra patches its own fog varyings into Sodium's terrain shader at locations 4 and 5. */
    @Test void sodiumVaryingsLeaveRoomForSodiumExtra() throws Exception {
        for (String stage : List.of("vsh", "fsh")) {
            String path = "/shaders/sodium/blocks/block_layer_opaque." + stage;
            String source;
            try (var in = SeasonShaderTest.class.getResourceAsStream(path)) {
                source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            }
            var m = java.util.regex.Pattern.compile("layout\\(location = (\\d+)\\)\\s+(?:flat\\s+)?(in|out)\\s").matcher(source);
            int found = 0;
            while (m.find()) {
                int location = Integer.parseInt(m.group(1));
                boolean varying = stage.equals("vsh") ? m.group(2).equals("out") : m.group(2).equals("in");
                if (!varying) continue;
                found++;
                assertFalse(location >= 4 && location <= 7, path + " uses location " + location + ", which Sodium Extra needs");
                assertTrue(location < 16, path + " uses location " + location + ", past what every driver offers");
            }
            assertEquals(9, found, path);
        }
    }

    @Test void codesFollowTheSeasonAndFadeOverItsLastDays() {
        assertEquals(0, SeasonClock.code(YEAR, at(1), 2));                     // spring
        assertEquals(12, SeasonClock.code(YEAR, at(8 + 3), 2));                // summer
        assertEquals(24, SeasonClock.code(YEAR, at(16), 2));                   // autumn, first moment
        assertEquals(36, SeasonClock.code(YEAR, at(24 + 5.9), 2));             // winter, before the fade
        assertEquals(6, SeasonClock.code(YEAR, at(7), 2));                     // spring, halfway into summer
        assertEquals(11, SeasonClock.code(YEAR, at(7.99), 2));
        assertEquals(36 + 6, SeasonClock.code(YEAR, at(31), 2));               // winter fades into spring
        assertEquals(1, SeasonClock.code(YEAR, at(7), 0) + 1);                 // no fade
    }

    @Test void unknownSeasonsAndOutOfOrderYearsDoNotFade() {
        var odd = new Calendar(List.of(season("spring"), season("monsoon"), season("winter")));
        assertEquals(FxTimeline.SEASON_NONE, SeasonClock.code(odd, odd.date(9 * Calendar.TICKS_PER_DAY, 0), 2));
        assertEquals(0, SeasonClock.code(odd, odd.date(7 * Calendar.TICKS_PER_DAY, 0), 2), "spring is not followed by summer");
    }

    @Test void theSeasonTimelineMarksTheNightVisionColour() {
        var files = new FxTimeline(List.of(), 4).datapack("test");
        assertEquals("{}", files.get("data/ucucraft_weather/world_clock/season.json"));
        var t = JsonParser.parseString(files.get("data/ucucraft_weather/timeline/fx_season.json")).getAsJsonObject();
        assertEquals(FxTimeline.SEASON_CLOCK, t.get("clock").getAsString());
        var keys = t.getAsJsonObject("tracks").getAsJsonObject("minecraft:visual/night_vision_color").getAsJsonArray("keyframes");
        assertEquals(49, keys.size());
        assertEquals("#959595", keys.get(0).getAsJsonObject().get("value").getAsString());
        assertEquals("#989897", keys.get(47).getAsJsonObject().get("value").getAsString());
        assertEquals("#999999", keys.get(48).getAsJsonObject().get("value").getAsString());
        assertEquals(47_500, FxTimeline.seasonTicks(47));
        assertEquals(48_500, FxTimeline.seasonTicks(FxTimeline.SEASON_NONE));
        assertTrue(files.get("data/minecraft/tags/timeline/in_overworld.json").contains("ucucraft_weather:fx_season"));
    }
}
