package net.ucucraft.weather.fx;

import static org.junit.jupiter.api.Assertions.*;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;
import javax.imageio.ImageIO;
import net.ucucraft.weather.world.FogChoice;
import org.junit.jupiter.api.Test;

/** The generated data pack and resource pack, and the clock arithmetic behind per-player looks. */
class FxTest {
    static final List<FxTimeline.FogLook> LOOKS = List.of(
        new FxTimeline.FogLook("mist", 0xC4CDD5, null, null, null, 20, 200, 0),
        new FxTimeline.FogLook("ash", 0x3A302B, 0x3D2C25, 0x3A2E2A, 0xFF9A5A, 7, 70, 0.5));

    @Test
    void timelinesAreValidAndOrdered() {
        var t = new FxTimeline(LOOKS, 16);
        Map<String, String> files = t.datapack("test");
        assertTrue(files.containsKey("pack.mcmeta"));
        var tag = JsonParser.parseString(files.get("data/minecraft/tags/timeline/in_overworld.json")).getAsJsonObject();
        var values = tag.getAsJsonArray("values").asList().stream().map(v -> v.getAsString()).toList();
        assertTrue(values.indexOf("ucucraft_weather:fx_pre") < values.indexOf("minecraft:day"), "fog is darkened by night");
        assertTrue(values.indexOf("ucucraft_weather:fx_post") > values.indexOf("minecraft:day"), "angles override day");
        assertTrue(values.containsAll(List.of("#minecraft:universal", "minecraft:moon", "minecraft:early_game")), "vanilla kept");
        for (String name : List.of("fx_pre", "fx_post")) {
            JsonObject tl = JsonParser.parseString(files.get("data/ucucraft_weather/timeline/" + name + ".json")).getAsJsonObject();
            assertFalse(tl.has("period_ticks"), "absolute clock time");
            for (var track : tl.getAsJsonObject("tracks").entrySet()) {
                long last = -1;
                var keys = track.getValue().getAsJsonObject().getAsJsonArray("keyframes");
                assertEquals(0, keys.get(0).getAsJsonObject().get("ticks").getAsLong(), track.getKey() + " starts neutral at 0");
                for (var k : keys) {
                    long ticks = k.getAsJsonObject().get("ticks").getAsLong();
                    assertTrue(ticks > last && ticks <= Integer.MAX_VALUE, track.getKey() + " keyframes increase within int");
                    last = ticks;
                }
                assertEquals(keys.get(0).getAsJsonObject().get("value"), keys.get(keys.size() - 1).getAsJsonObject().get("value"),
                    track.getKey() + " ends neutral");
            }
        }
    }

    @Test
    void anEclipseHidesTheVanillaSunAndMoonAtEveryLevel() {
        var t = new FxTimeline(LOOKS, 16);
        var layout = t.layout();
        var tracks = JsonParser.parseString(t.datapack("test").get("data/ucucraft_weather/timeline/fx_post.json"))
            .getAsJsonObject().getAsJsonObject("tracks");
        for (String body : List.of("minecraft:visual/sun_angle", "minecraft:visual/moon_angle")) {
            assertEquals("alpha_blend", tracks.getAsJsonObject(body).get("modifier").getAsString());
            for (int slot = 0; slot < layout.slots(); slot++) {
                boolean eclipse = slot >= layout.eclipseSlot(1) && slot <= layout.eclipseSlot(FxTimeline.ECLIPSE_LEVELS);
                var angle = valueAt(tracks, body, FxTimeline.clientTime(0, slot)).getAsJsonObject();
                assertEquals(eclipse ? 1 : 0, angle.get("alpha").getAsDouble(), 1e-9, body + " in slot " + slot);
                if (eclipse) assertEquals(180, angle.get("value").getAsDouble(), 1e-9, "straight down at any time of day");
            }
        }
        assertEquals("#00ffffff", valueAt(tracks, "minecraft:visual/sunrise_sunset_color",
            FxTimeline.clientTime(0, layout.eclipseSlot(1))).getAsString(), "no sunrise glow without a sun");
    }

    @Test
    void serverTimelineDarkensTheEclipseOnItsOwnClock() {
        Map<String, String> files = new FxTimeline(LOOKS, 16).datapack("test");
        assertEquals("{}", files.get("data/ucucraft_weather/world_clock/events.json"), "the event clock");
        var tag = JsonParser.parseString(files.get("data/minecraft/tags/timeline/in_overworld.json")).getAsJsonObject();
        assertTrue(tag.getAsJsonArray("values").asList().stream().anyMatch(v -> v.getAsString().equals("ucucraft_weather:fx_server")));
        JsonObject tl = JsonParser.parseString(files.get("data/ucucraft_weather/timeline/fx_server.json")).getAsJsonObject();
        assertEquals(FxTimeline.EVENT_CLOCK, tl.get("clock").getAsString());
        var tracks = tl.getAsJsonObject("tracks");
        assertEquals(1.0, valueAt(tracks, "minecraft:gameplay/sky_light_level", FxTimeline.serverTicks(0)).getAsDouble(), 1e-9, "no eclipse");
        assertEquals(0.27, valueAt(tracks, "minecraft:gameplay/sky_light_level",
            FxTimeline.serverTicks(FxTimeline.ECLIPSE_LEVELS)).getAsDouble(), 1e-6, "totality is as dark as night");
        assertTrue(valueAt(tracks, "minecraft:gameplay/monsters_burn", FxTimeline.serverTicks(FxTimeline.SHADE - 1)).getAsBoolean());
        assertFalse(valueAt(tracks, "minecraft:gameplay/monsters_burn", FxTimeline.serverTicks(FxTimeline.SHADE)).getAsBoolean(),
            "undead walk under the black sun");
        assertEquals("and", tracks.getAsJsonObject("minecraft:gameplay/monsters_burn").get("modifier").getAsString());
        for (var track : tracks.entrySet()) {
            var keys = track.getValue().getAsJsonObject().getAsJsonArray("keyframes");
            assertEquals(keys.get(0).getAsJsonObject().get("value"), keys.get(keys.size() - 1).getAsJsonObject().get("value"), "ends neutral");
        }
        double last = 2;
        for (int level = 1; level <= FxTimeline.ECLIPSE_LEVELS; level++) {
            double light = valueAt(tracks, "minecraft:gameplay/sky_light_level", FxTimeline.serverTicks(level)).getAsDouble();
            assertTrue(light < last, "darker with every level");
            last = light;
        }
    }

    /** The value of a constant track at a time. */
    private static com.google.gson.JsonElement valueAt(JsonObject tracks, String track, long ticks) {
        com.google.gson.JsonElement value = null;
        for (var frame : tracks.getAsJsonObject(track).getAsJsonArray("keyframes")) {
            if (frame.getAsJsonObject().get("ticks").getAsLong() > ticks) break;
            value = frame.getAsJsonObject().get("value");
        }
        return value;
    }

    @Test
    void celestialSlotsIncludeTheirOwnHaze() {
        var t = new FxTimeline(LOOKS, 16, new FxTimeline.SkyMist("ash", 0.35), new FxTimeline.SkyMist("mist", 0.1));
        var file = t.datapack("test").get("data/ucucraft_weather/timeline/fx_pre.json");
        var keys = JsonParser.parseString(file).getAsJsonObject().getAsJsonObject("tracks")
            .getAsJsonObject("minecraft:visual/fog_end_distance").getAsJsonArray("keyframes");
        for (int slot : List.of(t.layout().eclipseSlot(10), t.layout().auroraSlot(6))) {
            float distance = 65536;
            for (var frame : keys) {
                if (frame.getAsJsonObject().get("ticks").getAsLong() > FxTimeline.clientTime(0, slot)) break;
                distance = frame.getAsJsonObject().get("value").getAsFloat();
            }
            assertEquals(slot == t.layout().eclipseSlot(10) ? FxTimeline.fogEnd(LOOKS.get(1), 0.35)
                : FxTimeline.fogEnd(LOOKS.get(0), 0.1), distance, 0.26);
        }
    }

    @Test
    void fogThickensWithDensity() {
        var ash = LOOKS.get(1);
        assertEquals(7, FxTimeline.fogEnd(ash, 1), 1e-9);
        assertEquals(70, FxTimeline.fogEnd(ash, 0), 1e-9);
        assertTrue(FxTimeline.fogEnd(ash, 0.5) < 70 && FxTimeline.fogEnd(ash, 0.5) > 7);
        assertTrue(FxTimeline.fogStart(ash, 1) < FxTimeline.fogEnd(ash, 1));
    }

    @Test
    void clientTimeKeepsTimeOfDayAndMoon() {
        var layout = new FxTimeline(LOOKS, 16).layout();
        long full = 5_123_456L;
        for (int slot = 0; slot < layout.slots(); slot++) {
            long t = FxTimeline.clientTime(full, slot);
            assertEquals(full % 24_000, t % 24_000, "time of day");
            assertEquals((full / 24_000) % 8, (t / 24_000) % 8, "moon phase");
            assertTrue(t >= FxTimeline.BASE + slot * FxTimeline.SLOT && t < FxTimeline.BASE + (slot + 1) * FxTimeline.SLOT, "inside slot");
        }
    }

    @Test
    void lookChoice() {
        var sky = new SkyFx(new FxTimeline(LOOKS, 16).layout());
        var layout = sky.layout();
        assertEquals(-1, sky.choose(FogChoice.NONE, null));
        assertEquals(layout.fogSlot("ash", 16), sky.choose(new FogChoice("ash", 1, "t"), null));
        assertEquals(-1, sky.choose(new FogChoice("unknown", 1, "t"), null), "profile added after startup");
        var eclipse = new SkyFx.Look(SkyFx.Look.Kind.ECLIPSE, 1);
        assertEquals(layout.eclipseSlot(FxTimeline.ECLIPSE_LEVELS), sky.choose(new FogChoice("ash", 1, "t"), eclipse), "eclipse wins");
        var aurora = new SkyFx.Look(SkyFx.Look.Kind.AURORA, 0.5);
        assertEquals(layout.auroraSlot(3), sky.choose(new FogChoice("mist", 0.2, "t"), aurora));
        assertEquals(layout.fogSlot("mist", 13), sky.choose(new FogChoice("mist", 0.8, "t"), aurora), "thick fog hides the aurora");
        var blood = new SkyFx.Look(SkyFx.Look.Kind.BLOOD_MOON, 1);
        assertEquals(layout.bloodSlot(FxTimeline.BLOOD_LEVELS), sky.choose(new FogChoice("mist", 0.3, "t"), blood));
        assertEquals(layout.slots() - 1, layout.bloodSlot(FxTimeline.BLOOD_LEVELS), "blood moon slots come last");
        assertTrue(layout.bloodSlot(1) > layout.auroraSlot(FxTimeline.AURORA_LEVELS));
        assertEquals(-1, new SkyFx(null).choose(new FogChoice("ash", 1, "t"), eclipse), "no data pack");
    }

    @Test
    void resourcePackBuilds() throws Exception {
        var files = PackBuilder.files();
        var meta = JsonParser.parseString(new String(files.get("pack.mcmeta"))).getAsJsonObject().getAsJsonObject("pack");
        assertEquals(PackBuilder.RESOURCE_FORMAT, meta.get("min_format").getAsInt());
        for (String model : List.of(PackBuilder.AURORA_GREEN, PackBuilder.AURORA_VIOLET, PackBuilder.WAVE, PackBuilder.PLUME, PackBuilder.FUNNEL, PackBuilder.LAVA_JET,
                PackBuilder.ECLIPSE, PackBuilder.BLOOD_MOON)) {
            assertTrue(files.containsKey("assets/ucucraft_weather/items/" + model + ".json"), model);
            assertTrue(files.containsKey("assets/ucucraft_weather/models/item/" + model + ".json"), model);
        }
        for (var e : files.entrySet()) {
            if (e.getKey().endsWith(".json") || e.getKey().endsWith(".mcmeta")) JsonParser.parseString(new String(e.getValue()));
            if (e.getKey().endsWith(".png")) {
                var img = ImageIO.read(new ByteArrayInputStream(e.getValue()));
                assertNotNull(img, e.getKey());
                if (files.containsKey(e.getKey() + ".mcmeta")) assertEquals(0, img.getHeight() % img.getWidth(), e.getKey() + " frames");
            }
        }
        // Models only name textures the pack has.
        for (var e : files.entrySet())
            if (e.getKey().startsWith("assets/ucucraft_weather/models/"))
                for (var tex : JsonParser.parseString(new String(e.getValue())).getAsJsonObject().getAsJsonObject("textures").entrySet()) {
                    String path = tex.getValue().getAsString().replace("ucucraft_weather:", "assets/ucucraft_weather/textures/") + ".png";
                    assertTrue(files.containsKey(path), e.getKey() + " -> " + path);
                }
        assertArrayEquals(PackBuilder.zip(), PackBuilder.zip(), "stable bytes, stable hash");
        assertFalse(files.containsKey("assets/minecraft/textures/environment/celestial/moon/new_moon.png"));
        var corona = ImageIO.read(new ByteArrayInputStream(files.get("assets/ucucraft_weather/textures/item/eclipse_corona.png")));
        int c = corona.getWidth() / 2, half = corona.getWidth() / 8;
        assertEquals(0xFF000000, corona.getRGB(c, c), "black sun");
        assertEquals(0xFF000000, corona.getRGB(c - half, c - half), "square like the vanilla sun, not a disc");
        assertNotEquals(0xFF000000, corona.getRGB(c - half - 1, c), "the corona starts at the black square's edge");
        assertTrue(PackBuilder.CORONA_WIDTH / 4 > 9.6, "the black square covers the vanilla sun's face");
        var item = JsonParser.parseString(new String(files.get("assets/ucucraft_weather/items/blood_moon.json"))).getAsJsonObject();
        var tint = item.getAsJsonObject("model").getAsJsonArray("tints").get(0).getAsJsonObject();
        assertEquals("minecraft:custom_model_data", tint.get("type").getAsString(), "the blood moon reddens through its tint");
        var model = JsonParser.parseString(new String(files.get("assets/ucucraft_weather/models/item/blood_moon.json"))).getAsJsonObject();
        assertEquals(0, model.getAsJsonArray("elements").get(0).getAsJsonObject().getAsJsonObject("faces")
            .getAsJsonObject("north").get("tintindex").getAsInt());
    }
}
