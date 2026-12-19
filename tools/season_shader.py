"""Fit the season shader to the season colour maps.

    python3 tools/season_shader.py ~/Library/Application\\ Support/minecraft/versions/26.4/26.4.jar

Writes src/main/resources/shaders/include/seasons.glsl. Needs numpy and Pillow.

The terrain shader only sees the colour a block was tinted with, not the biome's temperature and
rainfall the colour maps are indexed by. Vanilla's grass, foliage and dry foliage maps give each
place its colour, and tools/seasons/<season>/<map>.png give the colour the same place has in that
season (tools/season_colormaps.py draws them). For each season this fits one cubic polynomial from
the vanilla colour to the season's colour over all three maps, so the shader can repaint any tint
it meets: biome blending mixes neighbouring colours, and the polynomial follows. Errors are printed;
about 1/255 on average for spring and summer, 3-5 for winter and autumn, where leaves and grass go
different ways from similar greens.

Away from the maps a cubic swings wildly (an orange autumn biome's grass came out magenta, leaf
litter bright green), so the shader also measures how far a tint is from the maps and fades the
repaint out between NEAR and FAR. Each map is almost flat in colour space (within 1.5/255 of a
plane), so the distance is the height above that plane together with how far the colour falls
outside the map's outline in it, a convex polygon of at most OUTLINE corners. The fit is then
checked on sampled tints and blends: nothing may come out purple or blue. Greens brighter than any
season map has are counted but allowed: near the jungle corner of the maps the autumn and winter
cubics overshoot the jungle's own green a little.

It also fits the brightness a map colour has from its hue and saturation, which the Sodium terrain
shaders use to take Sodium's face shading and ambient occlusion back out of a tint before repainting.
"""
import io
import sys
import zipfile
from itertools import combinations_with_replacement
from pathlib import Path

import numpy as np
from PIL import Image

HERE = Path(__file__).resolve().parent
OUT = HERE.parent / 'src/main/resources/shaders/include/seasons.glsl'
SEASONS = ('spring', 'summer', 'autumn', 'winter')
MAPS = ('grass', 'foliage', 'dry_foliage')
TERMS = [c for d in range(4) for c in combinations_with_replacement(range(3), d)]   # 1, r, g, b, rr, rg ... bbb

# Tints that never came from the maps, so the seasons left them alone: spruce, birch and mangrove
# leaves, lily pads, swamp and badlands grass and foliage.
FIXED = (0x619961, 0x80A755, 0x8DB127, 0x208030, 0x4C763C, 0x6A7039, 0x90814D, 0x9E814D)
# Colours from the Sundered Sea datapack's own biomes and vanilla's leaf litter, checked after the fit.
CHECK = (0xDF6827, 0xE68E30, 0x8C3A04, 0x7B5334, 0xB6DB61, 0xAAA64F)
NEAR, FAR = 6 / 255, 18 / 255     # distance from the maps over which the repaint fades out
OUTLINE = 12
# The dry foliage map is a small patch of browns where the cubic turns fast, so distance from it
# counts this many times over.
STRICT = dict(grass=1.0, foliage=1.0, dry_foliage=3.0)


def hull(points):
    """Convex hull, counter-clockwise (Andrew's monotone chain)."""
    pts = sorted(set(map(tuple, np.round(points, 6))))
    def half(seq):
        out = []
        for p in seq:
            while len(out) >= 2 and (out[-1][0] - out[-2][0]) * (p[1] - out[-2][1]) - (out[-1][1] - out[-2][1]) * (p[0] - out[-2][0]) <= 0:
                out.pop()
            out.append(p)
        return out
    lower, upper = half(pts), half(reversed(pts))
    return np.array(lower[:-1] + upper[:-1])


def outline(points, corners):
    """The hull with its least useful corners dropped until `corners` are left. Each corner dropped
    cuts a sliver off the map's colours; the check makes sure the slivers stay inside NEAR."""
    poly = hull(points)
    while len(poly) > corners:
        n = len(poly)
        cut = [abs(np.cross(poly[(i + 1) % n] - poly[i - 1], poly[i] - poly[i - 1])) / np.linalg.norm(poly[(i + 1) % n] - poly[i - 1]) for i in range(n)]
        poly = np.delete(poly, int(np.argmin(cut)), 0)
    return poly


def map_frame(colours, strict):
    """The plane a map lies in (origin, two axes, normal) and its outline in plane coordinates, all
    scaled by `strict` so distances from this map count that many times over."""
    origin = colours.mean(0)
    _, _, vt = np.linalg.svd(colours - origin, full_matrices=False)
    flat = (colours - origin) @ vt[:2].T
    poly = outline(flat, OUTLINE)
    poly = np.concatenate([poly, np.repeat(poly[-1:], OUTLINE - len(poly), 0)])     # pad to OUTLINE corners
    return origin, vt * strict, poly * strict, np.abs((colours - origin) @ vt[2]).max()


def map_distance(c, frames):
    best = np.full(len(c), np.inf)
    for origin, vt, poly, _ in frames:
        d = c - origin
        h, p = d @ vt[2], d @ vt[:2].T
        n = len(poly)
        inside = np.ones(len(c), bool)
        out = np.full(len(c), np.inf)
        for i in range(n):
            a, b = poly[i], poly[(i + 1) % n]
            e = b - a
            inside &= (e[0] * (p[:, 1] - a[1]) - e[1] * (p[:, 0] - a[0])) >= 0
            t = np.clip(((p - a) @ e) / max(e @ e, 1e-12), 0, 1)
            out = np.minimum(out, np.linalg.norm(p - (a + t[:, None] * e), axis=1))
        out[inside] = 0
        best = np.minimum(best, np.sqrt(h * h + out * out))
    return best


def smoothstep(a, b, x):
    t = np.clip((x - a) / (b - a), 0, 1)
    return t * t * (3 - 2 * t)


def weight(c, frames):
    """season_weight in the shader, for checking."""
    high, low = c.max(1), c.min(1)
    chroma = high - low
    safe = np.where(chroma > 0, chroma, 1)
    r, g, b = c.T
    hue = np.where(high == r, 60 * np.mod((g - b) / safe, 6), np.where(high == g, 60 * ((b - r) / safe + 2), 60 * ((r - g) / safe + 4)))
    w = smoothstep(.12, .16, chroma) * (1 - smoothstep(.76, .84, chroma)) * smoothstep(8, 14, hue) * (1 - smoothstep(150, 158, hue))
    w[chroma < .12] = 0
    for f in FIXED:
        w[np.all(np.abs(c * 255 - [f >> 16, (f >> 8) & 255, f & 255]) < 1.5, 1)] = 0
    return w * (1 - smoothstep(NEAR, FAR, map_distance(c, frames)))


def check(rows, frames, source, targets):
    """Repaint sampled tints, blends of map colours with the outside colours, and the outside colours
    themselves in every season; refuse purple and blue, count greens brighter than the season has."""
    rng = np.random.default_rng(1)
    hexes = np.array([[c >> 16, (c >> 8) & 255, c & 255] for c in FIXED + CHECK]) / 255
    picks = source[rng.integers(0, len(source), 400)]
    blends = np.concatenate([picks[:, None] * (1 - t) + hexes[None] * t for t in np.linspace(0, 1, 17)]).reshape(-1, 3)
    samples = np.concatenate([rng.random((60000, 3)), blends, hexes])
    w = weight(samples, frames)
    fixed = np.array([[c >> 16, (c >> 8) & 255, c & 255] for c in FIXED])
    on_maps = source[~np.any(np.all(np.abs(source[:, None] * 255 - fixed[None]) < 1.5, 2), 1)]
    on_maps = on_maps[weight(on_maps, frames) < 0.999]
    print(f'map colours not fully repainted: {len(on_maps)}')
    bad = len(on_maps)
    excess = lambda c: c[:, 1] - np.maximum(c[:, 0], c[:, 2])
    for season, coef, target in zip(SEASONS, rows, targets):
        out = samples + (np.clip(features(samples) @ coef, 0, 1) - samples) * w[:, None]
        high, low = out.max(1), out.min(1)
        purple = (out[:, 2] > out[:, 1] + 0.06) & (high - low > 0.15) & (w > 0)
        blown = (excess(out) > excess(target).max() + 0.06) & (excess(out) > excess(samples) + 0.1) & (w > 0)
        moved = np.abs(out - samples).max(1)
        print(f'{season:7} repainted {np.count_nonzero(w > 0)}, purple or blue {np.count_nonzero(purple)}, blown green {np.count_nonzero(blown)}, '
              f'largest change off the maps {moved[w < 0.999].max() * 255 if np.any(w < 0.999) else 0:.0f}/255')
        bad += np.count_nonzero(purple)
    if bad:
        raise SystemExit('the season fit repaints some tints purple or blue, or leaves map colours out; adjust NEAR, FAR, STRICT or OUTLINE')


def features(rgb):
    return np.stack([np.prod(rgb[:, list(t)], 1) if t else np.ones(len(rgb)) for t in TERMS], 1)


def main(jar):
    size = 256
    y, x = np.mgrid[0:size, 0:size]
    used = y >= x                                       # the maps are read only below the diagonal
    with zipfile.ZipFile(jar) as z:
        vanilla = {m: np.asarray(Image.open(io.BytesIO(z.read(f'assets/minecraft/textures/colormap/{m}.png'))).convert('RGB'), float) / 255 for m in MAPS}
    source = np.concatenate([vanilla[m][used] for m in MAPS])
    rows, targets = [], []
    for season in SEASONS:
        target = np.concatenate([np.asarray(Image.open(HERE.parent / 'tools/seasons' / season / f'{m}.png').convert('RGB'), float)[used] / 255 for m in MAPS])
        f = features(source)
        w, *_ = np.linalg.lstsq(f, target, rcond=None)
        err = np.abs(f @ w - target).max(1) * 255
        print(f'{season:7} mean {err.mean():.1f}/255, 95% within {np.percentile(err, 95):.1f}, worst {err.max():.1f}')
        rows.append(w)
        targets.append(target)
    # Sodium bakes shading into the colour; the shader finds how much from the brightness a map colour
    # of the same hue and saturation has. Quadratic in the colour scaled to a maximum of 1.
    scaled = source / source.max(1, keepdims=True)
    bf = features(scaled)[:, :10]
    bw, *_ = np.linalg.lstsq(bf, source.max(1), rcond=None)
    print(f'brightness from hue: mean {np.abs(bf @ bw - source.max(1)).mean() * 255:.1f}/255')
    frames = [map_frame(vanilla[m][used], STRICT[m]) for m in MAPS]
    for m, (_, _, poly, flat) in zip(MAPS, frames):
        print(f'{m:12} within {flat * 255:.1f}/255 of its plane, distance counted x{STRICT[m]:g}')
    check(rows, frames, source, targets)
    vec = lambda v: f'vec3({v[0]:.6f}, {v[1]:.6f}, {v[2]:.6f})'
    vec2 = lambda v: f'vec2({v[0]:.6f}, {v[1]:.6f})'
    planes = ',\n'.join(f'    {vec(o)}, {vec(vt[0])}, {vec(vt[1])}, {vec(vt[2])}' for o, vt, _, _ in frames)
    outlines = ',\n'.join('    ' + ', '.join(vec2(c) for c in poly) for _, _, poly, _ in frames)
    names = ['1'] + ['*'.join('rgb'[i] for i in t) for t in TERMS[1:]]
    coefficients = ',\n'.join(
        f'    // {season}\n' + ',\n'.join(f'    vec3({w[i, 0]:.6f}, {w[i, 1]:.6f}, {w[i, 2]:.6f})' for i in range(len(TERMS)))
        for season, w in zip(SEASONS, rows))
    fixed = ', '.join(f'vec3({c >> 16}, {(c >> 8) & 255}, {c & 255})' for c in FIXED)
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(f'''// Generated by tools/season_shader.py from tools/seasons/. Do not edit.
//
// Season colours for grass, leaves and leaf litter. Each season is a cubic polynomial from the
// vanilla tint to that season's tint, fitted over the vanilla colour maps. Terms per season, in
// order: {', '.join(names)}.
#ifndef UCUCRAFT_SEASONS_GLSL
#define UCUCRAFT_SEASONS_GLSL

const int SEASON_TERMS = {len(TERMS)};
const int SEASON_STEPS = 12;
const int SEASON_NONE = 63;

const vec3 SEASON_COEFFICIENTS[{len(TERMS) * len(SEASONS)}] = vec3[](
{coefficients}
);

const vec3 SEASON_FIXED[{len(FIXED)}] = vec3[]({fixed});

// Each colour map's plane in colour space (origin, two axes, normal) and its outline in that plane,
// {OUTLINE} corners counter-clockwise.
const int SEASON_MAPS = {len(MAPS)};
const int SEASON_OUTLINE = {OUTLINE};
const vec3 SEASON_PLANES[{4 * len(MAPS)}] = vec3[](
{planes}
);
const vec2 SEASON_OUTLINES[{OUTLINE * len(MAPS)}] = vec2[](
{outlines}
);

// How far a colour is from the nearest colour map: its height above the map's plane together with
// how far it falls outside the map's outline.
float season_map_distance(vec3 c) {{
    float best = 1e9;
    for (int m = 0; m < SEASON_MAPS; m++) {{
        vec3 d = c - SEASON_PLANES[4 * m];
        float h = dot(d, SEASON_PLANES[4 * m + 3]);
        vec2 p = vec2(dot(d, SEASON_PLANES[4 * m + 1]), dot(d, SEASON_PLANES[4 * m + 2]));
        bool inside = true;
        float outside = 1e9;
        for (int i = 0; i < SEASON_OUTLINE; i++) {{
            vec2 a = SEASON_OUTLINES[m * SEASON_OUTLINE + i];
            vec2 e = SEASON_OUTLINES[m * SEASON_OUTLINE + (i + 1) % SEASON_OUTLINE] - a;
            if (e.x * (p.y - a.y) - e.y * (p.x - a.x) < 0.0) inside = false;
            float t = clamp(dot(p - a, e) / max(dot(e, e), 1e-12), 0.0, 1.0);
            outside = min(outside, length(p - a - t * e));
        }}
        if (inside) outside = 0.0;
        best = min(best, sqrt(h * h + outside * outside));
    }}
    return best;
}}

vec3 season_look(int look, vec3 c) {{
    float r = c.r, g = c.g, b = c.b;
    float t[{len(TERMS)}] = float[]({', '.join(names)});
    vec3 sum = vec3(0.0);
    for (int i = 0; i < SEASON_TERMS; i++) sum += SEASON_COEFFICIENTS[look * SEASON_TERMS + i] * t[i];
    return clamp(sum, 0.0, 1.0);
}}

// The season code the lightmap carries in the two low bits of each channel (see lightmap.fsh).
int season_code(sampler2D lightmap) {{
    uvec3 c = uvec3(texelFetch(lightmap, ivec2(0, 0), 0).rgb * 255.0 + 0.5);
    return int((c.r & 3u) | ((c.g & 3u) << 2) | ((c.b & 3u) << 4));
}}

// How much a tint belongs to the colour maps: yellow-green to green and leaf-litter brown, not
// white (untinted), grey, water blue or redstone red, and near enough to the maps that the fit holds
// (custom biome colours, and their blends with their neighbours, keep their own colour).
float season_weight(vec3 c) {{
    float high = max(c.r, max(c.g, c.b)), low = min(c.r, min(c.g, c.b)), chroma = high - low;
    if (chroma < 0.12) return 0.0;
    for (int i = 0; i < {len(FIXED)}; i++) if (all(lessThan(abs(c * 255.0 - SEASON_FIXED[i]), vec3(1.5)))) return 0.0;
    float hue;
    if (high == c.r) hue = 60.0 * mod((c.g - c.b) / chroma, 6.0);
    else if (high == c.g) hue = 60.0 * ((c.b - c.r) / chroma + 2.0);
    else hue = 60.0 * ((c.r - c.g) / chroma + 4.0);
    float w = smoothstep(0.12, 0.16, chroma) * (1.0 - smoothstep(0.76, 0.84, chroma))
        * smoothstep(8.0, 14.0, hue) * (1.0 - smoothstep(150.0, 158.0, hue));
    if (w <= 0.0) return 0.0;
    return w * (1.0 - smoothstep({NEAR:.6f}, {FAR:.6f}, season_map_distance(c)));
}}

// A tint in the season the code names: look = code / SEASON_STEPS (spring, summer, autumn,
// winter), fading toward the next look over code % SEASON_STEPS.
vec3 season_tint(vec3 c, int code) {{
    if (code >= 4 * SEASON_STEPS) return c;
    float w = season_weight(c);
    if (w <= 0.0) return c;
    int look = code / SEASON_STEPS;
    vec3 now = season_look(look, c);
    float fade = float(code - look * SEASON_STEPS) / float(SEASON_STEPS);
    if (fade > 0.0) now = mix(now, season_look((look + 1) % 4, c), fade);
    return mix(c, now, w);
}}

const float SEASON_BRIGHTNESS[10] = float[]({', '.join(f'{v:.6f}' for v in bw)});

// The brightness of the map colour with this hue and saturation (n: the colour scaled to a maximum of 1).
float season_brightness(vec3 n) {{
    float r = n.r, g = n.g, b = n.b;
    float t[10] = float[](1.0, r, g, b, r*r, r*g, r*b, g*g, g*b, b*b);
    float sum = 0.0;
    for (int i = 0; i < 10; i++) sum += SEASON_BRIGHTNESS[i] * t[i];
    return clamp(sum, 0.05, 1.0);
}}

// Sodium multiplies each vertex colour by the face's shade (top 1, north and south 0.8, east and
// west 0.6, bottom 0.5) and by ambient occlusion (1, 0.8, 0.6, 0.4 or 0.2 for a full block's corner).
// For each of the four shades, the occlusion step that brings the colour closest to the brightness of
// the map colour with its hue gives the whole factor; on the map colours it is always the right one.
vec4 season_darkening(vec3 c) {{
    float high = max(c.r, max(c.g, c.b));
    if (high <= 0.0) return vec4(1.0);
    float expected = season_brightness(c / high);
    const vec4 SHADES = vec4(1.0, 0.8, 0.6, 0.5);
    vec4 factors;
    for (int s = 0; s < 4; s++) {{
        float best = 1.0, distance = 1e9;
        for (int a = 5; a >= 1; a--) {{
            float ao = 0.2 * float(a);
            if (ao * SHADES[s] < high - 0.002) break;
            float d = abs(log(high / (ao * SHADES[s])) - log(expected));
            if (d < distance) {{ distance = d; best = ao; }}
        }}
        factors[s] = best * SHADES[s];
    }}
    return factors;
}}

// Which of season_darkening's factors a face takes, from its normal and the camera-relative position:
// 0 top or slanted (cross plants are shaded as if they faced up), 1 north or south, 2 east or west,
// 3 bottom.
int season_face(vec3 normal, vec3 position) {{
    if (dot(normal, position) > 0.0) normal = -normal;
    vec3 a = abs(normalize(normal));
    if (max(a.x, max(a.y, a.z)) < 0.9) return 0;
    if (a.y >= a.x && a.y >= a.z) return normal.y > 0.0 ? 0 : 3;
    return a.z >= a.x ? 1 : 2;
}}

// season_tint for a colour Sodium already darkened by this factor.
vec3 season_tint_shaded(vec3 c, float factor, int code) {{
    if (code >= 4 * SEASON_STEPS) return c;
    return season_tint(min(c / factor, vec3(1.0)), code) * factor;
}}
#endif
''')
    print('wrote', OUT)


if __name__ == '__main__':
    main(sys.argv[1])
