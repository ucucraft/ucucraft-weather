package net.ucucraft.weather.fx;

import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.util.*;
import java.util.function.IntFunction;

/**
 * Real fog and sky looks for single players, carried by the client's own environment
 * attributes.
 *
 * <p>Since 26.x the client takes fog colour and distance, sky colour, sky light and the sun and
 * moon angles from timelines that follow the overworld clock. The server sets each player's
 * clock with {@code Player#setPlayerTime}, so a datapack timeline that only changes values far
 * in the future ({@link #BASE} onwards) gives every look its own range of clock time, a
 * <em>slot</em>. Shifting one player's clock into a slot shows that look to that player alone.
 * The shift is a multiple of the moon cycle, so time of day and moon phase stay as they are.
 *
 * <p>Two timelines are generated. {@code fx_pre} runs before vanilla {@code day}, so the
 * day-night multipliers still darken fog at night. {@code fx_post} runs after it, for values the
 * day timeline would override: the sun and moon angles (eclipse) and the night sky tint (aurora).
 *
 * <p>A third timeline, {@code fx_server}, follows the plugin's own paused clock
 * ({@link #EVENT_CLOCK}) instead of the overworld clock. It carries the server-side gameplay
 * values of a sky event: during an eclipse the server darkens the sky light level and lets
 * monsters walk in the shade, so natural spawning works as at night. The plugin moves
 * that clock to the level of the running eclipse ({@link #serverTicks}).
 *
 * <p>A fourth timeline, {@code fx_season}, follows the paused season clock ({@link #SEASON_CLOCK})
 * and sets the night vision colour to a marked colour that names the season and how far it has
 * faded toward the next ({@link #seasonColour}). The pack's lightmap shader reads the mark, shows
 * vanilla's night vision instead, and hands the season to the terrain shader, which repaints grass
 * and leaves. The clock is the same for everyone, so all players see the same season.
 *
 * <p>Pure Java (Gson only): the bootstrap writes the datapack with it before the server loads,
 * and the plugin maps looks to clock offsets with the same layout.
 */
public final class FxTimeline {
    public static final String NAMESPACE = "ucucraft_weather";
    /** The moon cycle in ticks: shifting by a multiple keeps time of day and moon phase. */
    public static final long PERIOD = 192_000;
    /** First tick of the first slot. Worlds stay far below it (about 2.4 years of uptime). */
    public static final long BASE = 8_000L * PERIOD;
    /** Ticks per slot: reserved span for one look. */
    public static final long SLOT = 2 * PERIOD;
    public static final int ECLIPSE_LEVELS = 10, AURORA_LEVELS = 6, BLOOD_LEVELS = 6;
    /** The plugin's world clock for server-side event values; paused at {@link #serverTicks}. */
    public static final String EVENT_CLOCK = NAMESPACE + ":events";
    /** Ticks of the event clock between two eclipse levels. */
    public static final int SERVER_STEP = 1000;
    /** From this eclipse level on, undead no longer burn in the dimmed sunlight. */
    public static final int SHADE = 6;
    /** The plugin's world clock for grass and leaf colours; paused at {@link #seasonTicks}. */
    public static final String SEASON_CLOCK = NAMESPACE + ":season";
    /** Season looks (spring, summer, autumn, winter) and fade steps from one to the next. */
    public static final int SEASON_LOOKS = 4, SEASON_STEPS = 12;
    /** The season code for "leave the colours as they are". */
    public static final int SEASON_NONE = 63;
    /** Data pack format of Minecraft 26.4. */
    public static final int DATA_FORMAT = 129;

    /**
     * A fog profile. Colours are RGB ints, null for "leave as is".
     *
     * @param near     fog end distance at full density (blocks)
     * @param far      fog end distance at the lowest density
     * @param darkness how much full density dims sky light (0..1)
     */
    public record FogLook(String key, int fog, Integer sky, Integer clouds, Integer light, double near, double far,
                          double darkness) {
        public FogLook {
            near = Math.max(2, near);
            far = Math.max(near + 1, far);
            darkness = Math.clamp(darkness, 0, 1);
        }
    }

    /** Which look a slot shows and at what level. Fog levels run 1..levels. */
    public record Layout(List<String> fogKeys, int levels) {
        public Layout {
            fogKeys = List.copyOf(fogKeys);
            levels = Math.clamp(levels, 2, 32);
        }

        public int slots() {
            return fogKeys.size() * levels + ECLIPSE_LEVELS + AURORA_LEVELS + BLOOD_LEVELS;
        }

        /** Slot of a fog profile at a level 1..levels, or -1 for an unknown profile. */
        public int fogSlot(String key, int level) {
            int i = fogKeys.indexOf(key);
            return i < 0 ? -1 : i * levels + Math.clamp(level, 1, levels) - 1;
        }

        public int eclipseSlot(int level) {
            return fogKeys.size() * levels + Math.clamp(level, 1, ECLIPSE_LEVELS) - 1;
        }

        public int auroraSlot(int level) {
            return fogKeys.size() * levels + ECLIPSE_LEVELS + Math.clamp(level, 1, AURORA_LEVELS) - 1;
        }

        public int bloodSlot(int level) {
            return fogKeys.size() * levels + ECLIPSE_LEVELS + AURORA_LEVELS + Math.clamp(level, 1, BLOOD_LEVELS) - 1;
        }

        /** Density 0..1 to a level 0..levels (0 means no fog). */
        public int fogLevel(double density) {
            return (int) Math.round(Math.clamp(density, 0, 1) * levels);
        }
    }

    /** Event clock time for an eclipse level 0..ECLIPSE_LEVELS (0: no server-side change). */
    public static long serverTicks(int eclipseLevel) {
        int level = Math.clamp(eclipseLevel, 0, ECLIPSE_LEVELS);
        return level == 0 ? 0 : (long) level * SERVER_STEP + SERVER_STEP / 2;
    }

    /** Season clock time for a code 0..SEASON_LOOKS * SEASON_STEPS - 1, or any other value for none. */
    public static long seasonTicks(int code) {
        int c = code >= 0 && code < SEASON_LOOKS * SEASON_STEPS ? code : SEASON_LOOKS * SEASON_STEPS;
        return c * 1000L + 500;
    }

    /**
     * The marked night vision colour for a season code; lightmap.fsh in the pack decodes it. Each
     * channel is 0x95 plus two bits of the code, at most 4/255 off vanilla's #999999, so players
     * without the pack see normal night vision.
     */
    public static String seasonColour(int code) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", 0x95 + (code & 3), 0x95 + (code >> 2 & 3), 0x95 + (code >> 4 & 3));
    }

    /** Equivalent time inside a look, preserving the local day and vanilla lunar phase. */
    public static long clientTime(long fullTime, int slot) {
        return BASE + slot * SLOT + Math.floorMod(fullTime, PERIOD);
    }

    public record SkyMist(String profile, double peak, double minimumEnd) {
        public SkyMist(String profile, double peak) { this(profile, peak, 0); }
    }

    private final Layout layout;
    private final Map<String, FogLook> looks;

    private final SkyMist eclipseMist, auroraMist, bloodMist;

    public FxTimeline(List<FogLook> fogs, int levels) {
        this(fogs, levels, null, null);
    }

    public FxTimeline(List<FogLook> fogs, int levels, SkyMist eclipseMist, SkyMist auroraMist) {
        this(fogs, levels, eclipseMist, auroraMist, null);
    }

    public FxTimeline(List<FogLook> fogs, int levels, SkyMist eclipseMist, SkyMist auroraMist, SkyMist bloodMist) {
        this.eclipseMist = eclipseMist;
        this.auroraMist = auroraMist;
        this.bloodMist = bloodMist;
        var map = new LinkedHashMap<String, FogLook>();
        for (FogLook f : fogs) map.put(f.key(), f);
        this.looks = Collections.unmodifiableMap(map);
        this.layout = new Layout(List.copyOf(map.keySet()), levels);
        long last = BASE + layout.slots() * SLOT;
        if (last > Integer.MAX_VALUE) throw new IllegalArgumentException("too many fog profiles or levels: " + layout.slots() + " slots");
    }

    public Layout layout() {
        return layout;
    }

    /** Vanilla day.json uses a cubic Bezier ease from noon to the following noon. */
    public static double sunRadians(long time) {
        double phase = Math.floorMod(time - 6000, 24000) / 24000.0;
        double lo = 0, hi = 1;
        for (int i = 0; i < 16; i++) {
            double mid = (lo + hi) * 0.5;
            if (bezier(mid, 0.362, 0.638) < phase) lo = mid; else hi = mid;
        }
        return 2 * Math.PI * bezier((lo + hi) * 0.5, 0.241, 0.759);
    }

    private static double bezier(double t, double a, double b) {
        return 3 * (1-t) * (1-t) * t * a + 3 * (1-t) * t*t * b + t*t*t;
    }

    // Values per slot

    private FogLook fogAt(int slot) {
        int i = slot / layout.levels();
        return slot < layout.fogKeys().size() * layout.levels() ? looks.get(layout.fogKeys().get(i)) : null;
    }

    private double fogDensity(int slot) {
        return (slot % layout.levels() + 1) / (double) layout.levels();
    }

    private int eclipseLevel(int slot) {
        int s = slot - layout.fogKeys().size() * layout.levels();
        return s >= 0 && s < ECLIPSE_LEVELS ? s + 1 : 0;
    }

    private int auroraLevel(int slot) {
        int s = slot - layout.fogKeys().size() * layout.levels() - ECLIPSE_LEVELS;
        return s >= 0 && s < AURORA_LEVELS ? s + 1 : 0;
    }

    private int bloodLevel(int slot) {
        int s = slot - layout.fogKeys().size() * layout.levels() - ECLIPSE_LEVELS - AURORA_LEVELS;
        return s >= 0 && s < BLOOD_LEVELS ? s + 1 : 0;
    }

    private SkyMist skyMist(int slot) {
        return eclipseLevel(slot) > 0 ? eclipseMist : auroraLevel(slot) > 0 ? auroraMist : bloodLevel(slot) > 0 ? bloodMist : null;
    }

    private FogLook distanceLook(int slot) {
        SkyMist mist = skyMist(slot);
        return mist == null || mist.peak() <= 0 ? fogAt(slot) : looks.get(mist.profile());
    }

    private double distanceDensity(int slot) {
        SkyMist mist = skyMist(slot);
        return mist == null ? fogDensity(slot) : mist.peak() * Math.max(eclipseLevel(slot) / (double) ECLIPSE_LEVELS,
            Math.max(auroraLevel(slot) / (double) AURORA_LEVELS, bloodLevel(slot) / (double) BLOOD_LEVELS));
    }

    /** Fog end distance of a profile at density d: geometric from far to near. */
    static double fogEnd(FogLook f, double d) {
        return f.far() * Math.pow(f.near() / f.far(), d);
    }

    /** Fog start as a share of the end: a soft edge when light, nether-like when thick. */
    static double fogStart(FogLook f, double d) {
        return fogEnd(f, d) * (0.4 - 0.32 * d);
    }

    // Converge on the same distant, almost transparent haze when switching profiles.
    private double renderEnd(FogLook f, int slot) {
        double d = distanceDensity(slot);
        double end = fogEnd(f, d);
        SkyMist sky = skyMist(slot);
        if (sky != null) return Math.max(end, sky.minimumEnd());
        if (d >= 0.25) return end;
        double t = Math.clamp((d - 1.0 / layout.levels()) / (0.25 - 1.0 / layout.levels()), 0, 1);
        return end * Math.pow(Math.max(384, f.far()) / end, 1 - t);
    }

    // Generation

    /** Datapack files, path → contents. */
    public Map<String, String> datapack(String description) {
        var gson = new GsonBuilder().disableHtmlEscaping().create();
        var out = new LinkedHashMap<String, String>();
        JsonObject meta = new JsonObject(), pack = new JsonObject();
        pack.addProperty("description", description);
        pack.addProperty("min_format", DATA_FORMAT);
        pack.addProperty("max_format", 999);
        meta.add("pack", pack);
        out.put("pack.mcmeta", gson.toJson(meta));

        // Replace the overworld tag to place fx_pre before the vanilla day timeline.
        JsonObject tag = new JsonObject();
        tag.addProperty("replace", true);
        JsonArray values = new JsonArray();
        values.add("#minecraft:universal");
        values.add(NAMESPACE + ":fx_pre");
        values.add("minecraft:day");
        values.add("minecraft:moon");
        values.add("minecraft:early_game");
        values.add(NAMESPACE + ":fx_post");
        values.add(NAMESPACE + ":fx_server");
        values.add(NAMESPACE + ":fx_season");
        tag.add("values", values);
        out.put("data/minecraft/tags/timeline/in_overworld.json", gson.toJson(tag));
        out.put("data/" + NAMESPACE + "/timeline/fx_pre.json", gson.toJson(pre()));
        out.put("data/" + NAMESPACE + "/timeline/fx_post.json", gson.toJson(post()));
        out.put("data/" + NAMESPACE + "/world_clock/events.json", "{}");
        out.put("data/" + NAMESPACE + "/timeline/fx_server.json", gson.toJson(server()));
        out.put("data/" + NAMESPACE + "/world_clock/season.json", "{}");
        out.put("data/" + NAMESPACE + "/timeline/fx_season.json", gson.toJson(season()));
        return out;
    }

    private JsonObject pre() {
        var tracks = new LinkedHashMap<String, JsonObject>();
        tracks.put("minecraft:visual/fog_color", track("alpha_blend", "#00000000", slot -> {
            FogLook f = fogAt(slot);
            if (f != null) return argb(Math.min(1, 1.4 * fogDensity(slot)), f.fog());
            int e = eclipseLevel(slot);
            return e > 0 ? argb(0.9 * e / ECLIPSE_LEVELS, 0x0A0D18) : null;
        }));
        tracks.put("minecraft:visual/fog_start_distance", track("add", 0f, slot -> {
            FogLook f = distanceLook(slot);
            return f == null ? null : round(renderEnd(f, slot) * (0.4 - 0.32 * distanceDensity(slot)));
        }));
        tracks.put("minecraft:visual/fog_end_distance", track("minimum", 65536f, slot -> {
            FogLook f = distanceLook(slot);
            return f == null ? null : round(renderEnd(f, slot));
        }));
        tracks.put("minecraft:visual/sky_fog_end_distance", track("minimum", 65536f, slot -> {
            FogLook f = distanceLook(slot);
            return f == null ? null : round(renderEnd(f, slot) * 1.2);
        }));
        tracks.put("minecraft:visual/cloud_fog_end_distance", track("minimum", 65536f, slot -> {
            FogLook f = distanceLook(slot);
            return f == null ? null : round(renderEnd(f, slot) * 2.5);
        }));
        tracks.put("minecraft:visual/sky_color", track("alpha_blend", "#00000000", slot -> {
            FogLook f = fogAt(slot);
            if (f != null) {
                double d = fogDensity(slot);
                return f.sky() != null ? argb(0.85 * d, f.sky()) : argb(0.7 * Math.pow(d, 1.5), f.fog());
            }
            int e = eclipseLevel(slot);
            return e > 0 ? argb(0.94 * e / ECLIPSE_LEVELS, 0x0B1020) : null;
        }));
        tracks.put("minecraft:visual/cloud_color", track("multiply", "#ffffffff", slot -> {
            FogLook f = fogAt(slot);
            if (f != null && f.clouds() != null) return "#ff" + hex(lerpRgb(0xFFFFFF, f.clouds(), fogDensity(slot)));
            int e = eclipseLevel(slot), b = bloodLevel(slot);
            if (b > 0) return "#ff" + hex(lerpRgb(0xFFFFFF, 0xB0484A, b / (double) BLOOD_LEVELS));
            return e > 0 ? "#ff" + hex(lerpRgb(0xFFFFFF, 0x1A1C26, e / (double) ECLIPSE_LEVELS)) : null;
        }));
        tracks.put("minecraft:visual/sky_light_color", track("alpha_blend", "#00000000", slot -> {
            FogLook f = fogAt(slot);
            if (f != null && f.light() != null) return argb(0.55 * fogDensity(slot), f.light());
            int e = eclipseLevel(slot);
            return e > 0 ? argb(0.6 * e / ECLIPSE_LEVELS, 0x7A80FF) : null;
        }));
        tracks.put("minecraft:visual/sky_light_factor", track("multiply", 1f, slot -> {
            FogLook f = fogAt(slot);
            if (f != null) return f.darkness() > 0 ? round2(1 - f.darkness() * fogDensity(slot)) : null;
            int e = eclipseLevel(slot);
            return e > 0 ? round2(1 - 0.78 * e / ECLIPSE_LEVELS) : null;
        }));
        tracks.put("minecraft:visual/star_brightness", track("maximum", 0f, slot -> {
            int e = eclipseLevel(slot);
            return e > 0 ? round2(0.55 * e / ECLIPSE_LEVELS) : null;
        }));
        return timeline(tracks);
    }

    private JsonObject post() {
        var tracks = new LinkedHashMap<String, JsonObject>();
        // An eclipse turns the vanilla sun and moon straight down, out of sight whatever the time, and
        // drops the sunrise glow: the pack's black sun is alone in the sky.
        for (String body : List.of("sun_angle", "moon_angle"))
            tracks.put("minecraft:visual/" + body, track("alpha_blend", angle(0, 0), slot -> eclipseLevel(slot) > 0 ? angle(180, 1) : null));
        tracks.put("minecraft:visual/sunrise_sunset_color", track("multiply", "#ffffffff", slot -> eclipseLevel(slot) > 0 ? "#00ffffff" : null));
        // After day, so night does not erase them. Aurora: a dark blue sky, faint green ground light
        // and brighter stars. Blood moon: a deep red night and red moonlight on the ground.
        tracks.put("minecraft:visual/sky_color", track("alpha_blend", "#00000000", slot -> {
            int a = auroraLevel(slot), b = bloodLevel(slot);
            return a > 0 ? argb(0.52 * a / AURORA_LEVELS, 0x101B34) : b > 0 ? argb(0.62 * b / BLOOD_LEVELS, 0x3C0709) : null;
        }));
        tracks.put("minecraft:visual/fog_color", track("alpha_blend", "#00000000", slot -> {
            int a = auroraLevel(slot), b = bloodLevel(slot);
            return a > 0 ? argb(0.42 * a / AURORA_LEVELS, 0x1C3A42) : b > 0 ? argb(0.58 * b / BLOOD_LEVELS, 0x521012) : null;
        }));
        tracks.put("minecraft:visual/sky_light_color", track("alpha_blend", "#00000000", slot -> {
            int a = auroraLevel(slot), b = bloodLevel(slot);
            return a > 0 ? argb(0.45 * a / AURORA_LEVELS, 0xA6E6DA) : b > 0 ? argb(0.62 * b / BLOOD_LEVELS, 0xFF4A3A) : null;
        }));
        tracks.put("minecraft:visual/sky_light_factor", track("multiply", 1f, slot -> {
            int a = auroraLevel(slot), b = bloodLevel(slot);
            return a > 0 ? round2(1 + 0.16 * a / AURORA_LEVELS) : b > 0 ? round2(1 + 0.22 * b / BLOOD_LEVELS) : null;
        }));
        tracks.put("minecraft:visual/star_brightness", track("maximum", 0f, slot -> {
            int a = auroraLevel(slot);
            return a > 0 ? round2(0.50 + 0.22 * a / AURORA_LEVELS) : null;
        }));
        return timeline(tracks);
    }

    /** Gameplay values on the event clock: the eclipse darkens the server's sky light and shades the undead. */
    private JsonObject server() {
        var tracks = new LinkedHashMap<String, JsonObject>();
        tracks.put("minecraft:gameplay/sky_light_level", serverTrack("multiply", 1f,
            level -> round2(1 - 0.7333 * level / ECLIPSE_LEVELS)));
        tracks.put("minecraft:gameplay/monsters_burn", serverTrack("and", true, level -> level < SHADE));
        JsonObject t = timeline(tracks);
        t.addProperty("clock", EVENT_CLOCK);
        return t;
    }

    /** The season code as a marked night vision colour, one code per 1000 ticks of the season clock. */
    private static JsonObject season() {
        JsonArray keys = new JsonArray();
        for (int code = 0; code <= SEASON_LOOKS * SEASON_STEPS; code++) {
            JsonObject k = new JsonObject();
            k.addProperty("ticks", code * 1000);
            k.addProperty("value", code < SEASON_LOOKS * SEASON_STEPS ? seasonColour(code) : "#999999");
            keys.add(k);
        }
        JsonObject track = new JsonObject();
        track.addProperty("ease", "constant");
        track.add("keyframes", keys);
        JsonObject t = timeline(Map.of("minecraft:visual/night_vision_color", track));
        t.addProperty("clock", SEASON_CLOCK);
        return t;
    }

    private static JsonObject serverTrack(String modifier, Object neutral, IntFunction<Object> value) {
        JsonArray keys = new JsonArray();
        Object previous = null;
        for (int level = 0; level <= ECLIPSE_LEVELS + 1; level++) {
            Object v = level == 0 || level > ECLIPSE_LEVELS ? neutral : value.apply(level);
            if (v.equals(previous)) continue;
            JsonObject k = new JsonObject();
            k.addProperty("ticks", level * SERVER_STEP);
            value(k, v);
            keys.add(k);
            previous = v;
        }
        JsonObject t = new JsonObject();
        t.addProperty("ease", "constant");
        t.addProperty("modifier", modifier);
        t.add("keyframes", keys);
        return t;
    }

    private static void value(JsonObject key, Object v) {
        if (v instanceof Number n) key.addProperty("value", n);
        else if (v instanceof Boolean b) key.addProperty("value", b);
        else if (v instanceof JsonObject o) key.add("value", o);
        else key.addProperty("value", v.toString());
    }

    private static JsonObject timeline(Map<String, JsonObject> tracks) {
        JsonObject t = new JsonObject(), tr = new JsonObject();
        t.addProperty("clock", "minecraft:overworld");
        tracks.forEach(tr::add);
        t.add("tracks", tr);
        return t;
    }

    /**
     * A constant-eased track: the neutral value outside the slots and in slots where
     * {@code value} gives null, and the slot's value from its first tick.
     */
    private JsonObject track(String modifier, Object neutral, IntFunction<Object> value) {
        JsonArray keys = new JsonArray();
        Object previous = null;
        int slots = layout.slots();
        for (int slot = -1; slot <= slots; slot++) {
            Object v = slot < 0 || slot == slots ? neutral : Objects.requireNonNullElse(value.apply(slot), neutral);
            if (v.equals(previous)) continue;
            long ticks = slot < 0 ? 0 : BASE + slot * SLOT;
            JsonObject k = new JsonObject();
            k.addProperty("ticks", (int) ticks);
            value(k, v);
            keys.add(k);
            previous = v;
        }
        JsonObject t = new JsonObject();
        t.addProperty("ease", "constant");
        t.addProperty("modifier", modifier);
        t.add("keyframes", keys);
        return t;
    }

    // Helpers

    /** An angle for {@code alpha_blend}: alpha 0 keeps the timeline's own angle, 1 replaces it. */
    private static JsonObject angle(float degrees, float alpha) {
        JsonObject o = new JsonObject();
        o.addProperty("value", degrees);
        o.addProperty("alpha", alpha);
        return o;
    }

    static String argb(double alpha, int rgb) {
        int a = (int) Math.round(Math.clamp(alpha, 0, 1) * 255);
        return String.format(Locale.ROOT, "#%02x%s", a, hex(rgb));
    }

    static String hex(int rgb) {
        return String.format(Locale.ROOT, "%06x", rgb & 0xFFFFFF);
    }

    public static int lerpRgb(int from, int to, double t) {
        int r = (int) Math.round(((from >> 16) & 255) + (((to >> 16) & 255) - ((from >> 16) & 255)) * t);
        int g = (int) Math.round(((from >> 8) & 255) + (((to >> 8) & 255) - ((from >> 8) & 255)) * t);
        int b = (int) Math.round((from & 255) + ((to & 255) - (from & 255)) * t);
        return (r << 16) | (g << 8) | b;
    }

    private static Float round(double v) {
        return (float) Math.round(v * 2) / 2f;
    }

    private static Float round2(double v) {
        return (float) Math.round(v * 100) / 100f;
    }
}
