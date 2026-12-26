package net.ucucraft.weather.fx;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import javax.imageio.ImageIO;

/**
 * Builds the weather resource pack in memory: the eclipse moon and corona, the blood moon, item
 * models for display-entity effects (aurora curtains, tsunami wave, eruption plume and lava jet, tornado funnel),
 * sound events, and the season shaders that repaint grass and leaves (see {@link SeasonClock}). Textures are drawn here, so the pack needs no art files and is rebuilt on every
 * start. Sun and moon pieces are square, like vanilla's.
 */
public final class PackBuilder {
    public static final String NS = FxTimeline.NAMESPACE;
    /** Resource pack format of Minecraft 26.4. */
    public static final int RESOURCE_FORMAT = 104;
    public static final int AURORA_PANELS = 48;
    public static final int MAX_AURORA_PANELS = 80;

    /** Item models the plugin puts on display entities. */
    public static final String AURORA_GREEN = "aurora_green", AURORA_VIOLET = "aurora_violet", WAVE = "wave",
        PLUME = "plume", FUNNEL = "funnel", LAVA_JET = "lava_jet", ECLIPSE = "eclipse_corona", ECLIPSE_MOON = "eclipse_moon",
        BLOOD_MOON = "blood_moon", RIFT = "rift", RIFT_CURTAIN = "rift_curtain_";
    /** Curtain models of the Nether rift, side by side. */
    public static final int RIFT_CURTAINS = 4;

    /*
     * Sizes in the sky, for displays 64 blocks away. Vanilla draws the sun as a 60-block quad 100
     * blocks up whose bright square is 8 of 32 texture pixels: 15 blocks at 100, 9.6 at 64. The
     * moon's quad is 40 blocks and its face 6 of 32 pixels: 4.8 blocks at 64.
     */
    /** Distance of sun and moon displays from the eye. */
    public static final float SKY_DISTANCE = 64;
    /** Width of the eclipse moon at 64 blocks: a little over the sun's 9.6, so totality hides it all. */
    public static final float MOON_WIDTH = 10;
    /** The corona texture is four moon widths across; its black centre is the moon. */
    public static final float CORONA_WIDTH = 4 * MOON_WIDTH;
    /** Width of the blood moon sheet: its face (20 of 64 pixels) is 5.2 blocks, over vanilla's 4.8. */
    public static final float BLOOD_MOON_WIDTH = 5.2f * 64 / 20;

    /** Overlay folder of the season shaders, used by clients on {@link #RESOURCE_FORMAT} only. */
    public static final String SHADER_OVERLAY = "season_shaders_" + RESOURCE_FORMAT;
    /** Bundled shader (under /shaders/ in the jar and the pack) and the namespace it goes in. */
    /** Bundled shader, namespace, path under the namespace's shaders folder. */
    private static final String[][] SHADERS = {
        {"core/lightmap.fsh", "minecraft", "core/lightmap.fsh"},
        {"core/terrain.vsh", "minecraft", "core/terrain.vsh"},
        {"include/seasons.glsl", NS, "include/seasons.glsl"},
        // Sodium draws chunks with its own shaders, loaded from resource packs like vanilla's.
        {"sodium/blocks/block_layer_opaque.vsh", "sodium", "blocks/block_layer_opaque.vsh"},
        {"sodium/blocks/block_layer_opaque.fsh", "sodium", "blocks/block_layer_opaque.fsh"}};

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private PackBuilder() {}

    /** Every file of the pack, path → bytes. */
    public static Map<String, byte[]> files() throws IOException {
        return files(AURORA_PANELS);
    }

    private static Map<String, byte[]> files(int curtains) throws IOException {
        var out = new LinkedHashMap<String, byte[]>();
        JsonObject meta = new JsonObject(), pack = new JsonObject();
        pack.addProperty("description", "UCUCraft Weather: eclipse, aurora, waves, eruptions and sounds");
        pack.addProperty("min_format", RESOURCE_FORMAT);
        pack.addProperty("max_format", 999);
        meta.add("pack", pack);
        // The season shaders replace vanilla's lightmap and terrain shaders, which change between
        // versions: an overlay for this resource format only, so other clients skip them.
        JsonObject overlays = new JsonObject(), entry = new JsonObject();
        JsonArray entries = new JsonArray();
        entry.addProperty("min_format", RESOURCE_FORMAT);
        entry.addProperty("max_format", RESOURCE_FORMAT);
        entry.addProperty("directory", SHADER_OVERLAY);
        entries.add(entry);
        overlays.add("entries", entries);
        meta.add("overlays", overlays);
        // Sodium warns that a pack replacing terrain.vsh breaks it; this pack brings Sodium's too.
        JsonObject sodium = new JsonObject();
        JsonArray ignored = new JsonArray();
        ignored.add("terrain.vsh");
        sodium.add("ignored_shaders", ignored);
        meta.add("sodium", sodium);
        json(out, "pack.mcmeta", meta);
        for (String[] shader : SHADERS) {
            try (var in = PackBuilder.class.getResourceAsStream("/shaders/" + shader[0])) {
                if (in == null) throw new IOException("missing bundled shader " + shader[0]);
                out.put(SHADER_OVERLAY + "/assets/" + shader[1] + "/shaders/" + shader[2], in.readAllBytes());
            }
        }

        out.put("assets/" + NS + "/textures/item/" + ECLIPSE + ".png", png(corona(64)));
        sheet(out, ECLIPSE, ECLIPSE);
        out.put("assets/" + NS + "/textures/item/" + ECLIPSE_MOON + ".png", png(eclipseMoon(16)));
        sheet(out, ECLIPSE_MOON, ECLIPSE_MOON);
        out.put("assets/" + NS + "/textures/item/" + BLOOD_MOON + ".png", png(bloodMoon(64)));
        tintedSheet(out, BLOOD_MOON, BLOOD_MOON);

        // Four adjacent display models crop the same animated sheet. More geometry doesn't
        // require a full animation strip per entity, and neighbouring panels stay in phase.
        for (int layer = 0; layer < 2; layer++) {
            int panels = (curtains + 1 - layer) / 2;
            for (int start = 0; start < panels; start += 4) {
                int count = Math.min(4, panels - start);
                String id = auroraModel(2 * start + layer);
                texture(out, id, aurora(start, count, panels, layer == 1), layer == 1 ? 9 : 7);
                for (int part = 0; part < count; part++) {
                    String model = auroraModel(2 * (start + part) + layer);
                    sheet(out, model, id, 16.0 * part / count, 16.0 * (part + 1) / count);
                }
            }
        }
        texture(out, RIFT, rift(128, 24), 4);
        sheet(out, RIFT, RIFT);
        texture(out, "rift_curtain", purple(aurora(0, RIFT_CURTAINS, RIFT_CURTAINS, true)), 5);
        for (int part = 0; part < RIFT_CURTAINS; part++)
            sheet(out, RIFT_CURTAIN + part, "rift_curtain", 16.0 * part / RIFT_CURTAINS, 16.0 * (part + 1) / RIFT_CURTAINS);
        texture(out, "wave", water(32, 16), 3);
        texture(out, "foam", foam(32, 8), 3);
        texture(out, "plume", plume(64, 8), 6);
        texture(out, "funnel", funnel(64, 12), 2);
        texture(out, "lava", lava(16, 16), 2);

        sheet(out, PLUME, "plume");
        sheet(out, FUNNEL, "funnel");
        model(out, LAVA_JET, lavaJet());
        model(out, WAVE, wave());
        json(out, "assets/" + NS + "/sounds.json", Sounds.json());
        return out;
    }

    public static String auroraModel(int index) {
        String base = (index & 1) == 0 ? AURORA_GREEN : AURORA_VIOLET;
        return index < 2 ? base : base + "_" + (index / 2);
    }

    public static byte[] zip() throws IOException {
        return zip(AURORA_PANELS);
    }


    static byte[] zip(Map<String, byte[]> files) throws IOException {
        var bytes = new ByteArrayOutputStream();
        try (var zip = new ZipOutputStream(bytes)) {
            for (var e : files.entrySet()) {
                var entry = new ZipEntry(e.getKey());
                entry.setTime(0);                       // stable hash across rebuilds
                zip.putNextEntry(entry);
                zip.write(e.getValue());
                zip.closeEntry();
            }
        }
        return bytes.toByteArray();
    }

    static byte[] zip(int curtains) throws IOException {
        return zip(files(curtains));
    }

    // Files

    private static void json(Map<String, byte[]> out, String path, Object json) {
        out.put(path, GSON.toJson(json).getBytes(StandardCharsets.UTF_8));
    }

    private static void texture(Map<String, byte[]> out, String name, BufferedImage strip, int frametime) throws IOException {
        out.put("assets/" + NS + "/textures/item/" + name + ".png", png(strip));
        JsonObject anim = new JsonObject(), mcmeta = new JsonObject();
        anim.addProperty("frametime", frametime);
        anim.addProperty("interpolate", true);
        mcmeta.add("animation", anim);
        json(out, "assets/" + NS + "/textures/item/" + name + ".png.mcmeta", mcmeta);
    }

    /** A model and the item definition that names it. */
    private static void model(Map<String, byte[]> out, String id, JsonObject model) {
        json(out, "assets/" + NS + "/models/item/" + id + ".json", model);
        JsonObject def = new JsonObject(), m = new JsonObject();
        m.addProperty("type", "minecraft:model");
        m.addProperty("model", NS + ":item/" + id);
        def.add("model", m);
        json(out, "assets/" + NS + "/items/" + id + ".json", def);
    }

    /** A flat two-sided sheet 3 × 3 blocks at scale 1. */
    private static void sheet(Map<String, byte[]> out, String id, String texture) {
        sheet(out, id, texture, 0, 16);
    }

    private static void sheet(Map<String, byte[]> out, String id, String texture, double left, double right) {
        JsonObject model = base(texture);
        JsonObject plane = element(new int[]{-16, -16, 8}, new int[]{32, 32, 8}, "#t", "north", "south");
        for (String side : new String[]{"north", "south"}) {
            JsonArray uv = new JsonArray();
            uv.add(left);
            uv.add(0);
            uv.add(right);
            uv.add(16);
            plane.getAsJsonObject("faces").getAsJsonObject(side).add("uv", uv);
        }
        model.getAsJsonArray("elements").add(plane);
        model(out, id, model);
    }

    /** A sheet whose colour is multiplied by the item's first custom model data colour (white by default). */
    private static void tintedSheet(Map<String, byte[]> out, String id, String texture) {
        JsonObject model = base(texture);
        JsonObject plane = element(new int[]{-16, -16, 8}, new int[]{32, 32, 8}, "#t", "north", "south");
        for (String side : new String[]{"north", "south"}) plane.getAsJsonObject("faces").getAsJsonObject(side).addProperty("tintindex", 0);
        model.getAsJsonArray("elements").add(plane);
        json(out, "assets/" + NS + "/models/item/" + id + ".json", model);
        JsonObject def = new JsonObject(), m = new JsonObject(), tint = new JsonObject();
        m.addProperty("type", "minecraft:model");
        m.addProperty("model", NS + ":item/" + id);
        tint.addProperty("type", "minecraft:custom_model_data");
        tint.addProperty("index", 0);
        tint.addProperty("default", 0xFFFFFF);
        JsonArray tints = new JsonArray();
        tints.add(tint);
        m.add("tints", tints);
        def.add("model", m);
        json(out, "assets/" + NS + "/items/" + id + ".json", def);
    }

    private static JsonObject lavaJet() {
        JsonObject model = base("lava");
        model.get("elements").getAsJsonArray().add(element(new int[]{2, -16, 2}, new int[]{14, 32, 14}, "#t",
            "north", "south", "east", "west", "up"));
        return model;
    }

    /**
     * A breaking wave 3 blocks long (x), facing north (−z): a water body, a forward-leaning crest,
     * a curling foam lip and foam at its foot.
     */
    private static JsonObject wave() {
        JsonObject model = base("wave");
        model.getAsJsonObject("textures").addProperty("f", NS + ":item/foam");
        JsonArray el = model.getAsJsonArray("elements");
        el.add(element(new int[]{-16, -16, 2}, new int[]{32, 6, 32}, "#t", "north", "south", "up", "east", "west"));
        JsonObject crest = element(new int[]{-16, 4, 4}, new int[]{32, 20, 24}, "#t", "north", "south", "up", "east", "west");
        crest.add("rotation", rotation(8, 6, 14, -22.5));
        el.add(crest);
        JsonObject lip = element(new int[]{-16, 16, -8}, new int[]{32, 24, 10}, "#f", "north", "up", "down", "east", "west");
        lip.add("rotation", rotation(8, 20, 2, 45));
        el.add(lip);
        el.add(element(new int[]{-16, -16, -6}, new int[]{32, -9, 3}, "#f", "north", "up", "east", "west"));
        return model;
    }

    private static JsonObject base(String texture) {
        JsonObject model = new JsonObject(), textures = new JsonObject();
        textures.addProperty("t", NS + ":item/" + texture);
        textures.addProperty("particle", NS + ":item/" + texture);
        model.add("textures", textures);
        model.add("elements", new JsonArray());
        return model;
    }

    private static JsonObject element(int[] from, int[] to, String texture, String... faces) {
        JsonObject e = new JsonObject(), fs = new JsonObject();
        e.add("from", ints(from));
        e.add("to", ints(to));
        e.addProperty("shade", false);
        e.addProperty("light_emission", 15);
        for (String face : faces) {
            JsonObject f = new JsonObject();
            f.add("uv", ints(new int[]{0, 0, 16, 16}));
            f.addProperty("texture", texture);
            fs.add(face, f);
        }
        e.add("faces", fs);
        return e;
    }

    private static JsonObject rotation(double x, double y, double z, double angle) {
        JsonObject r = new JsonObject();
        JsonArray origin = new JsonArray();
        origin.add(x);
        origin.add(y);
        origin.add(z);
        r.add("origin", origin);
        r.addProperty("axis", "x");
        r.addProperty("angle", angle);
        return r;
    }

    private static JsonArray ints(int[] values) {
        JsonArray a = new JsonArray();
        for (int v : values) a.add(v);
        return a;
    }

    private static byte[] png(BufferedImage image) throws IOException {
        var out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    // Textures

    /**
     * Eclipse at totality, in the square style of the vanilla sun: the moon's black square
     * (the middle quarter) ringed by a thin pink chromosphere and a white-blue corona with
     * streamers. Pixel art: no smoothing between texels.
     */
    static BufferedImage corona(int size) {
        var img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        double c = (size - 1) / 2.0, half = size / 8.0;                        // moon: a quarter of the width
        var noise = new Noise(7);
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                double dx = x - c, dy = y - c, square = Math.max(Math.abs(dx), Math.abs(dy)), a = Math.atan2(dy, dx);
                if (square < half) {
                    img.setRGB(x, y, 0xFF000000);
                    continue;
                }
                double out = (square - half) / (size / 2.0 - half);               // 0 at the limb, 1 at the edge
                double streamers = 0.5 + 0.5 * noise.periodic(a / (2 * Math.PI) * 8, out * 1.2, 8);
                double glow = Math.exp(-out * 4.6) * streamers + Math.exp(-out * 12) * 0.7;
                double ring = square - half < 1 ? 1 : 0;                           // chromosphere, one pixel
                double i = Math.min(1, glow + ring * 0.7);
                i = Math.round(i * 6) / 6.0;                                       // a few flat steps, like vanilla art
                int red = clamp(215 + 40 * i + ring * 40), green = clamp(225 + 30 * i - ring * 90), blue = clamp(255 - ring * 40);
                img.setRGB(x, y, argb(clamp(255 * i * edge(square, size / 2.0)), red, green, blue));
            }
        return img;
    }

    /** The moon in front of the sun during the partial phases: an opaque dark square with a faint rim. */
    static BufferedImage eclipseMoon(int size) {
        var img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(23);
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                boolean rim = x == 0 || y == 0 || x == size - 1 || y == size - 1;
                double n = noise.periodic(x / 4.0, y / 4.0, 4);
                int l = clamp(16 + 8 * n + (rim ? 10 : 0));
                img.setRGB(x, y, argb(255, l, clamp(l * 1.05), clamp(l * 1.35)));
            }
        return img;
    }

    /**
     * The blood moon: a square full moon of chunky grey craters (the middle 20 of 64 pixels) in a
     * soft halo. Drawn pale; the item tint turns it red as the event deepens.
     */
    static BufferedImage bloodMoon(int size) {
        var img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        int face = Math.round(size * 20 / 64f), from = (size - face) / 2, to = from + face;
        double c = (size - 1) / 2.0, half = face / 2.0;
        var noise = new Noise(29);
        for (int y = 0; y < size; y++)
            for (int x = 0; x < size; x++) {
                if (x >= from && x < to && y >= from && y < to) {
                    // Two texels per moon pixel for the blocky vanilla look.
                    int mx = (x - from) / 2, my = (y - from) / 2;
                    double n = noise.periodic(mx / 2.5, my / 2.5, 4) * 0.6 + noise.periodic(mx / 1.2, my / 1.2, 8) * 0.4;
                    boolean crater = n < 0.38;
                    int l = clamp(crater ? 150 + 60 * n : 205 + 50 * n);
                    img.setRGB(x, y, argb(255, l, l, clamp(l * 0.96)));
                    continue;
                }
                double out = (Math.max(Math.abs(x - c), Math.abs(y - c)) - half) / (size / 2.0 - half);
                double glow = Math.round(Math.exp(-out * 3.4) * 0.55 * 8) / 8.0;
                img.setRGB(x, y, argb(clamp(255 * glow * edge(Math.max(Math.abs(x - c), Math.abs(y - c)), size / 2.0)), 255, 236, 226));
            }
        return img;
    }

    /** Sample a continuous band of light in sky coordinates. All motion loops at the last frame. */
    private static BufferedImage aurora(int start, int count, int panels, boolean high) {
        final int size = 96, frames = 36;
        var image = new BufferedImage(size, size * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(high ? 73 : 11);
        for (int f = 0; f < frames; f++) {
            double phase = 2 * Math.PI * f / frames;
            for (int x = 0; x < size; x++) {
                double u = (start + count * x / (double)(size - 1)) / panels;
                double a = 2 * Math.PI * u;
                // Long folds travel in one direction while small ripples run along their edge.
                double wave = (high ? 1.35 : 1.85) * a + (high ? -phase + 1.6 : phase);
                double pleat = 4.2 * a + 0.9 * Math.sin(wave) - phase;
                double base = 0.235 + 0.088 * Math.sin(wave) + 0.041 * Math.sin(pleat)
                    + 0.017 * Math.cos(3 * pleat + 0.7 * Math.sin(phase));
                double drift = u + 0.012 * Math.sin(wave) + 0.006 * Math.sin(pleat);
                double activity = noise.periodic(9 * drift, 2.2 + 0.7 * Math.sin(phase + a), 12);
                double pulse = Math.pow(0.5 + 0.5 * Math.cos(2 * a - phase + 0.7 * Math.sin(pleat)), 4);
                double height = 0.22 + 0.23 * activity + 0.17 * pulse;
                double fade = Math.min(1, Math.min(u, 1 - u) * 7);
                double luminosity = fade * fade * (3 - 2 * fade) * (0.53 + 0.36 * activity + 0.24 * pulse);
                double tilt = (0.5 - u) * 0.045 + 0.008 * Math.sin(wave);
                for (int y = 0; y < size; y++) {
                    double v = 1 - y / (double)(size - 1);
                    double dy = v - base;
                    double field = drift - tilt * dy;
                    double streaks = 0.35 * noise.periodic(43 * field, 1.2, 64)
                        + 0.40 * noise.periodic(129 * field, 3.3, 160)
                        + 0.25 * noise.periodic(287 * field, 2.6, 320);
                    double ray = Math.min(1, 2.5 * streaks * streaks * streaks);
                    double altitude = Math.max(0, dy) / height;
                    double rim = gaussian(dy / 0.029);
                    double halo = gaussian(dy / (dy < 0 ? 0.072 : 0.29));
                    double veil = gaussian(dy / (dy < 0 ? 0.036 : height * (0.68 + 0.6 * ray)));
                    double light = 0.17 * halo + 0.35 * rim + veil * (0.20 + 0.74 * ray);
                    double opacity = luminosity * Math.min(1, light) * (high ? 0.68 : 0.94)
                        * Math.min(1, (1 - v) * 6);
                    // A thin pink fringe below the brightest green folds. Diffuse red-violet above.
                    int low = high ? 0x59DFD4 : 0x56FF9E;
                    int mid = high ? 0x8398EF : 0x42DEB8;
                    int rgb = FxTimeline.lerpRgb(low, mid, Math.min(1, altitude * 1.8));
                    rgb = FxTimeline.lerpRgb(rgb, high ? 0xF083AF : 0xAA82EB,
                        Math.clamp((altitude - 0.48) * 1.45, 0, 1));
                    rgb = FxTimeline.lerpRgb(rgb, 0xE9FFF1, 0.37 * rim * (0.45 + ray));
                    rgb = FxTimeline.lerpRgb(rgb, 0xF477AD, (high ? 0.1 : 0.74) * pulse * gaussian((dy + 0.037) / 0.021));
                    image.setRGB(x, f * size + y, (clamp(255 * opacity) << 24) | rgb);
                }
            }
        }
        return image;
    }

    /** Half the width of the rift's tear at a height 0..1, as a share of its widest: pointed at both ends. */
    public static double tear(double height) {
        double h = Math.clamp(height, 0, 1);
        return Math.pow(Math.sin(Math.PI * Math.pow(h, 0.85)), 0.8);
    }

    /** The widest half-width of the tear on its sheet, as a share of half the sheet. */
    public static final double TEAR = 0.34;

    /** The Nether rift: a ragged tear with a dark, churning inside, a burning rim and purple rays around it. */
    private static BufferedImage rift(int size, int frames) {
        var image = new BufferedImage(size, size * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(29);
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames, phase = 2 * Math.PI * t;
            for (int y = 0; y < size; y++) {
                double v = 1 - (y + 0.5) / size, h = (v - 0.03) / 0.94;
                double shift = 0.035 * Math.sin(5 * v + phase) + 0.02 * Math.sin(13 * v - 2 * phase);
                for (int x = 0; x < size; x++) {
                    double u = 2 * (x + 0.5) / size - 1, side = u < 0 ? 0 : 7;
                    double ragged = 0.75 + 0.5 * noise.periodic(16 * v + side, 4 * t, 16) - 0.12 * Math.sin(40 * v + 3 * phase);
                    double width = h <= 0 || h >= 1 ? 0 : TEAR * tear(h) * ragged;
                    double out = Math.abs(u - shift) - width;
                    double ends = Math.min(1, Math.min(v, 1 - v) * 9) * Math.min(1, (1 - Math.abs(u)) * 5);
                    double alpha;
                    int rgb;
                    if (out < 0) {
                        double deep = Math.min(1, -out / 0.16);
                        double swirl = noise.periodic(6 * u + 1.5 * Math.sin(4 * v + phase) + 8, 8 * v - 8 * t, 8)
                            * noise.periodic(13 * u + 16, 16 * v + 16 * t, 16);
                        rgb = FxTimeline.lerpRgb(0x16032E, 0x8E2BFF, Math.min(1, 1.9 * swirl));
                        rgb = FxTimeline.lerpRgb(0xE27BFF, rgb, Math.sqrt(deep));
                        alpha = 0.94;
                    } else {
                        double streak = 0.55 * noise.periodic(24 * u + 32, 2 * v - 4 * t, 64) + 0.45 * noise.periodic(61 * u + 128, 4 * v - 4 * t, 128);
                        double ray = Math.min(1, 2.4 * streak * streak);
                        double body = h <= 0 || h >= 1 ? 0 : Math.pow(tear(h), 0.6);
                        alpha = ends * body * Math.min(1, 0.75 * Math.exp(-out * 11) + 0.75 * ray * Math.exp(-out * 3.6));
                        rgb = FxTimeline.lerpRgb(0xC65BFF, 0x6A1FE0, Math.min(1, out * 2.6));
                    }
                    double rim = h <= 0 || h >= 1 ? 0 : gaussian(out / 0.022);
                    rgb = FxTimeline.lerpRgb(rgb, 0xFFE3FF, 0.85 * rim);
                    image.setRGB(x, f * size + y, (clamp(255 * Math.max(alpha, rim * 0.95)) << 24) | rgb);
                }
            }
        }
        return image;
    }

    /** The aurora in the rift's colours: violet at the foot, magenta above, white where it is brightest. */
    private static BufferedImage purple(BufferedImage aurora) {
        int size = aurora.getWidth();
        for (int y = 0; y < aurora.getHeight(); y++) {
            double v = 1 - (y % size) / (double) (size - 1);
            for (int x = 0; x < size; x++) {
                int argb = aurora.getRGB(x, y), alpha = argb >>> 24;
                int rgb = FxTimeline.lerpRgb(0x7A2BFF, 0xD04BFF, Math.min(1, v * 1.6));
                aurora.setRGB(x, y, (Math.min(255, alpha * 5 / 4) << 24) | FxTimeline.lerpRgb(rgb, 0xF6D2FF, Math.max(0, alpha / 255.0 - 0.45)));
            }
        }
        return aurora;
    }

    private static double gaussian(double x) {
        return Math.exp(-x * x);
    }

    /** Animated sea water: deep blue with moving light ripples, a little translucent. */
    static BufferedImage water(int s, int frames) {
        var img = new BufferedImage(s, s * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(11);
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames;
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) {
                    double u = x / (double) s, v = y / (double) s;
                    double n = noise.periodic(u * 4 + t * 4, v * 4 + t * 4, 4) * 0.6 + noise.periodic(u * 8 - t * 8, v * 8, 8) * 0.4;
                    double crest = Math.pow(Math.max(0, n - 0.55) / 0.45, 2);
                    int r = clamp(18 + 40 * n + 150 * crest), g = clamp(78 + 70 * n + 140 * crest), b = clamp(150 + 60 * n + 80 * crest);
                    img.setRGB(x, f * s + y, argb(clamp(205 + 40 * crest), r, g, b));
                }
        }
        return img;
    }

    /** White churning foam with holes. */
    static BufferedImage foam(int s, int frames) {
        var img = new BufferedImage(s, s * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(13);
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames;
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) {
                    double n = noise.periodic(x / (double) s * 6 + t * 6, y / (double) s * 6, 6);
                    double a = Math.clamp((n - 0.3) / 0.4, 0, 1);
                    int l = clamp(215 + 40 * n);
                    img.setRGB(x, f * s + y, argb(clamp(235 * a), l, l, clamp(l + 8)));
                }
        }
        return img;
    }

    /** Billowing ash cloud, lit orange from below, soft round edge. */
    static BufferedImage plume(int s, int frames) {
        var img = new BufferedImage(s, s * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(17);
        double c = (s - 1) / 2.0;
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames;
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) {
                    double u = x / (double) s, v = y / (double) s, r = Math.hypot(x - c, y - c) / (s / 2.0);
                    double n = noise.periodic(u * 4, v * 4 - t * 4, 4) * 0.65 + noise.periodic(u * 8 + t * 8, v * 8, 8) * 0.35;
                    double a = Math.clamp((1 - r) * 2.2 + (n - 0.5) * 1.6, 0, 1);
                    double lit = Math.pow(Math.max(0, v - 0.55) / 0.45, 2) * (0.6 + 0.4 * n);
                    int base = clamp(46 + 60 * n);
                    img.setRGB(x, f * s + y, argb(clamp(240 * a), clamp(base + 190 * lit), clamp(base * 0.92 + 80 * lit), clamp(base * 0.85)));
                }
        }
        return img;
    }

    /** One slice of a tornado: dark streaks racing sideways, soft at the sides and where slices overlap. */
    static BufferedImage funnel(int s, int frames) {
        var img = new BufferedImage(s, s * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(23);
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames;
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) {
                    double u = x / (double) s, v = y / (double) s, side = Math.abs(2 * u - 1), end = Math.abs(2 * v - 1);
                    // Seen from outside, the streaks bunch up toward the edges like on a turning cylinder.
                    double around = Math.asin(Math.clamp(2 * u - 1, -1, 1)) / Math.PI;
                    double n = noise.periodic(around * 4 + v * 4 + t * 4, v * 8, 4) * 0.6 + noise.periodic(around * 8 + v * 8 + t * 8, v * 16, 8) * 0.4;
                    double a = Math.clamp((1 - side) * 4 + (n - 0.5) * 1.4, 0, 1) * Math.clamp((1 - end) * 1.7, 0, 1) * (0.72 + 0.28 * n);
                    int base = clamp((52 + 78 * n) * (1 - 0.35 * side * side));
                    img.setRGB(x, f * s + y, argb(clamp(250 * a), base, clamp(base * 1.02), clamp(base * 1.08)));
                }
        }
        return img;
    }

    /** Bright flowing lava, opaque. */
    static BufferedImage lava(int s, int frames) {
        var img = new BufferedImage(s, s * frames, BufferedImage.TYPE_INT_ARGB);
        var noise = new Noise(19);
        for (int f = 0; f < frames; f++) {
            double t = f / (double) frames;
            for (int y = 0; y < s; y++)
                for (int x = 0; x < s; x++) {
                    double n = noise.periodic(x / (double) s * 3, y / (double) s * 3 + t * 3, 3);
                    img.setRGB(x, f * s + y, argb(255, 255, clamp(80 + 170 * n), clamp(20 + 90 * Math.pow(n, 3))));
                }
        }
        return img;
    }

    private static double edge(double r, double max) {
        return Math.clamp((max - r) / (max * 0.12), 0, 1);
    }

    private static int clamp(double v) {
        return (int) Math.round(Math.clamp(v, 0, 255));
    }

    private static int argb(int a, int r, int g, int b) {
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /** Smooth value noise in 0..1 that tiles every {@code period} units in x and y. */
    static final class Noise {
        private final double[] grid = new double[256];

        Noise(long seed) {
            var random = new SplittableRandom(seed);
            for (int i = 0; i < grid.length; i++) grid[i] = random.nextDouble();
        }

        private double at(int x, int y, int period) {
            x = Math.floorMod(x, period);
            y = Math.floorMod(y, period);
            return grid[(x * 31 + y * 17 + (x * y) % 7) & 255];
        }

        double periodic(double x, double y, int period) {
            int x0 = (int) Math.floor(x), y0 = (int) Math.floor(y);
            double fx = smooth(x - x0), fy = smooth(y - y0);
            double a = at(x0, y0, period), b = at(x0 + 1, y0, period), c = at(x0, y0 + 1, period), d = at(x0 + 1, y0 + 1, period);
            return (a + (b - a) * fx) + ((c + (d - c) * fx) - (a + (b - a) * fx)) * fy;
        }

        private static double smooth(double t) {
            return t * t * (3 - 2 * t);
        }
    }
}
