#version 330
#extension GL_ARB_separate_shader_objects : require

// UCUCraft Weather: vanilla's lightmap, plus the season for terrain.vsh.
//
// The season comes in as the night vision colour, which the fx_season timeline sets to
// #95..#98 per channel, two bits of the code each (code 0..47, see FxTimeline.seasonColour). That is
// next to vanilla's #999999, so it looks right without this pack too; here night vision uses vanilla's grey. The code goes out in the two low bits of each channel of every
// texel, at most 3/255 darker than vanilla. Without the mark the code is 63: no season, vanilla tints.

layout(std140) uniform LightmapInfo {
    float SkyFactor;
    float BlockFactor;
    float NightVisionFactor;
    float DarknessScale;
    float BossOverlayWorldDarkeningFactor;
    float BrightnessFactor;
    vec3 BlockLightTint;
    vec3 SkyLightColor;
    vec3 AmbientColor;
    vec3 NightVisionColor;
} lightmapInfo;

layout(location = 0) in vec2 texCoord;

layout(location = 0) out vec4 fragColor;

const vec3 VANILLA_NIGHT_VISION = vec3(0.6);

float get_brightness(float level) {
    return level / (4.0 - 3.0 * level);
}

vec3 notGamma(vec3 color) {
    float maxComponent = max(max(color.x, color.y), color.z);
    float maxInverted = 1.0f - maxComponent;
    float maxScaled = 1.0f - maxInverted * maxInverted * maxInverted * maxInverted;
    return color * (maxScaled / maxComponent);
}

float parabolicMixFactor(float level) {
    return (2.0 * level - 1.0) * (2.0 * level - 1.0);
}

int seasonCode() {
    ivec3 c = ivec3(floor(lightmapInfo.NightVisionColor * 255.0 + 0.5)) - 149;
    if (any(lessThan(c, ivec3(0))) || any(greaterThan(c, ivec3(3))) || c.b == 3) return 63;
    return c.r + 4 * c.g + 16 * c.b;
}

void main() {
    int code = seasonCode();
    vec3 nightVision = code == 63 ? lightmapInfo.NightVisionColor : VANILLA_NIGHT_VISION;

    float block_level = floor(texCoord.x * 16) / 15;
    float sky_level = floor(texCoord.y * 16) / 15;

    float block_brightness = get_brightness(block_level) * lightmapInfo.BlockFactor;
    float sky_brightness = get_brightness(sky_level) * lightmapInfo.SkyFactor;

    vec3 nightVisionColor = nightVision * lightmapInfo.NightVisionFactor;
    vec3 color = max(lightmapInfo.AmbientColor, nightVisionColor);

    color += lightmapInfo.SkyLightColor * sky_brightness;

    vec3 BlockLightColor = mix(lightmapInfo.BlockLightTint, vec3(1.0), 0.9 * parabolicMixFactor(block_level));
    color += BlockLightColor * block_brightness;

    color = mix(color, color * vec3(0.7, 0.6, 0.6), lightmapInfo.BossOverlayWorldDarkeningFactor);

    color = color - vec3(lightmapInfo.DarknessScale);

    color = clamp(color, 0.0, 1.0);
    vec3 notGamma = notGamma(color);
    color = mix(color, notGamma, lightmapInfo.BrightnessFactor);

    vec3 bytes = floor(color * 255.0 + 0.5);
    bytes = bytes - mod(bytes, 4.0) + vec3(code & 3, (code >> 2) & 3, (code >> 4) & 3);
    fragColor = vec4(bytes / 255.0, 1.0);
}
