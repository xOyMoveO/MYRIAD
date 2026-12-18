#version 330
#extension GL_ARB_separate_shader_objects : require

#include <minecraft:fog.glsl>
#include <minecraft:dynamictransforms.glsl>
#include <minecraft:globals.glsl>

uniform sampler2D Sampler0;

layout(location = 0) in float sphericalVertexDistance;
layout(location = 1) in float cylindricalVertexDistance;
layout(location = 2) in vec2 texCoord0;
layout(location = 3) in vec4 vertexColor;
layout(location = 4) in vec3 worldPosMod;
layout(location = 5) in float viewDistance;

layout(location = 0) out vec4 fragColor;

float hash2(vec2 p) {
    p = mod(p, 64.0);
    vec3 p3 = fract(vec3(p.xyx) * vec3(0.1031, 0.1030, 0.0973));
    p3 += dot(p3, p3.yzx + 33.33);
    return fract((p3.x + p3.y) * p3.z);
}

float noise2(vec2 p) {
    vec2 i = floor(p);
    vec2 f = fract(p);
    vec2 u = f * f * (3.0 - 2.0 * f);
    float a = hash2(i + vec2(0.0, 0.0));
    float b = hash2(i + vec2(1.0, 0.0));
    float c = hash2(i + vec2(0.0, 1.0));
    float d = hash2(i + vec2(1.0, 1.0));
    return mix(mix(a, b, u.x), mix(c, d, u.x), u.y);
}

float ridged2(vec2 p) {
    float n1 = noise2(p);
    float r1 = 1.0 - abs(n1 * 2.0 - 1.0);
    float n2 = noise2(p * 2.0 + vec2(n1 * 1.6, -n1 * 1.3));
    float r2 = 1.0 - abs(n2 * 2.0 - 1.0);
    return r1 * r1 * 0.58 + r2 * r2 * 0.42;
}

vec3 moltenRamp(float t) {
    t = clamp(t, 0.0, 1.0);
    vec3 c0 = vec3(0.22, 0.03, 0.02); // dark basalt-crimson contrast edge
    vec3 c1 = vec3(0.74, 0.12, 0.04); // deep magma crimson
    vec3 c2 = vec3(0.98, 0.44, 0.07); // molten vermilion orange
    vec3 c3 = vec3(1.00, 0.82, 0.30); // liquid furnace gold
    vec3 c4 = vec3(1.00, 0.99, 0.92); // white-hot crack core
    if (t < 0.25) return mix(c0, c1, t / 0.25);
    if (t < 0.55) return mix(c1, c2, (t - 0.25) / 0.30);
    if (t < 0.82) return mix(c2, c3, (t - 0.55) / 0.27);
    return mix(c3, c4, (t - 0.82) / 0.18);
}

void main() {
    vec4 tex = texture(Sampler0, texCoord0);
    float rawAlpha = tex.a * vertexColor.a * ColorModulator.a;
    if (rawAlpha < 0.008) {
        discard;
    }

    float sec = GameTime * 1200.0;
    float detailFade = 1.0 - smoothstep(22.0, 52.0, viewDistance);

    // Continuous world-XZ domain-warped magma flow & crust fissure veins.
    vec2 xz = worldPosMod.xz * 2.0;
    float flowA = noise2(xz + vec2(sec * 0.55, -sec * 0.42));
    float flowB = noise2(xz * 2.0 + vec2(-sec * 0.85, sec * 0.65) + vec2(flowA * 1.7));
    float veins = ridged2(xz * 2.0 + vec2(flowA * 1.5, flowB * 1.5) + vec2(sec * 0.35, -sec * 0.28));
    float shimmer = 0.5 + 0.5 * sin(sec * 4.5 + flowA * 6.2831);

    // Detect untextured fissure/corridor quads (FENJUE_GROUND samples pure white center of vanilla glow).
    float chroma = max(tex.r, max(tex.g, tex.b)) - min(tex.r, min(tex.g, tex.b));
    bool isFissure = (chroma < 0.05 && tex.r > 0.92 && tex.a > 0.85);

    vec3 tint = vertexColor.rgb * ColorModulator.rgb;
    vec3 rgb;
    float outAlpha = rawAlpha;

    if (isFissure) {
        // Transform flat magma cracks / corridor rails into living volcanic fissures with glowing veins.
        float tintLuma = dot(tint, vec3(0.32, 0.54, 0.14));
        float crustHeat = clamp(tintLuma * 0.78 + veins * 0.42 * detailFade + (flowB - 0.5) * 0.22 * detailFade, 0.0, 1.0);
        vec3 molten = moltenRamp(crustHeat);
        // Preserve authored route/rail color identity (gold warn vs crimson magma vs ash cool) while adding molten veins.
        rgb = mix(tint, molten, 0.58 * detailFade);
        float crackCore = smoothstep(0.62, 0.94, veins) * (0.20 + 0.12 * shimmer) * detailFade * smoothstep(0.28, 0.70, tintLuma);
        rgb = clamp(rgb + vec3(1.0, 0.92, 0.68) * crackCore, 0.0, 1.0);
    } else {
        // Textured HD ground ring & swirling fire-sea field: sharpen glowing lava currents and outer rim contrast.
        float texHeat = dot(tex.rgb, vec3(0.32, 0.54, 0.14));
        float bodyMask = smoothstep(0.08, 0.55, tex.a) * detailFade;
        float liveHeat = clamp(texHeat + (veins * 0.26 + (flowB - 0.5) * 0.16) * bodyMask * smoothstep(0.18, 0.85, texHeat), 0.0, 1.0);
        vec3 tintedTex = tex.rgb * tint;
        vec3 furnace = moltenRamp(liveHeat) * tint;
        rgb = mix(tintedTex, furnace, 0.36 * bodyMask);

        // Crisp dark outer edge contrast in daylight + subtle shimmering molten core.
        float corePop = smoothstep(0.66, 0.96, liveHeat) * (0.14 + 0.14 * veins * detailFade);
        rgb = clamp(rgb + vec3(1.0, 0.91, 0.68) * corePop, 0.0, 1.0);

        float fringe = (1.0 - smoothstep(0.16, 0.56, tex.a)) * detailFade;
        outAlpha = clamp(rawAlpha + ((flowB - 0.5) * 0.14 + (veins - 0.5) * 0.08) * fringe, 0.0, 1.0);
        if (outAlpha < 0.008) {
            discard;
        }
    }

    vec4 color = vec4(rgb, outAlpha);
    fragColor = apply_fog(color, sphericalVertexDistance, cylindricalVertexDistance,
        FogEnvironmentalStart, FogEnvironmentalEnd, FogRenderDistanceStart, FogRenderDistanceEnd, FogColor);
}
